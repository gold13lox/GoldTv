package app.reelbox.tv.player

import android.app.ActivityManager
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import app.reelbox.tv.data.AppSettings
import app.reelbox.tv.data.Net
import okhttp3.OkHttpClient
import java.util.Locale
import java.util.concurrent.TimeUnit

object PlayerFactory {

    /** What the player is for. Each gets its own buffer sizes, timeouts and retry rules. */
    enum class Mode { VOD, LIVE, TILE }

    private const val MB = 1024 * 1024

    /** Buffer sizes in ms (+ a byte cap) for one mode/preset. */
    private data class Buffers(
        val minMs: Int,
        val maxMs: Int,
        val startMs: Int,
        val rebufferMs: Int,
        val backMs: Int,
        val bytes: Int,
    )

    /**
     * "low" = fast zapping, small buffer; "balanced"; "max" = big buffer for flaky providers / VPN.
     * Start thresholds are kept short so zapping is quick; the after-rebuffer threshold is larger so
     * a stream that stalled once refills properly instead of stuttering again a second later.
     */
    private fun buffers(mode: Mode, preset: String): Buffers = when (mode) {
        // Multi-view: 2–4 of these at once on a 1–2 GB stick.
        Mode.TILE -> Buffers(4_000, 12_000, 1_500, 3_000, 0, 10 * MB)
        Mode.LIVE -> when (preset) {
            "low" -> Buffers(8_000, 30_000, 1_500, 3_000, 0, 32 * MB)
            "max" -> Buffers(25_000, 60_000, 5_000, 10_000, 0, 96 * MB)
            else -> Buffers(15_000, 45_000, 2_500, 5_000, 0, 64 * MB)
        }
        Mode.VOD -> when (preset) {
            "low" -> Buffers(15_000, 50_000, 2_000, 4_000, 10_000, 48 * MB)
            "max" -> Buffers(50_000, 180_000, 5_000, 10_000, 30_000, 160 * MB)
            else -> Buffers(30_000, 90_000, 2_500, 5_000, 20_000, 96 * MB)
        }
    }

    /** How long a stream may sit buffering before the player reconnects it. */
    fun stallTimeoutMs(preset: String, live: Boolean): Long = if (live) {
        when (preset) { "low" -> 6_000L; "max" -> 12_000L; else -> 8_000L }
    } else {
        when (preset) { "low" -> 15_000L; "max" -> 30_000L; else -> 20_000L }
    }

    /** HLS live: how far behind the live edge to sit (clamped by ExoPlayer to the playlist window). */
    fun liveOffsetMs(preset: String): Long = when (preset) { "low" -> 10_000L; "max" -> 24_000L; else -> 15_000L }

    // ---- HTTP ----

    // Share the app's connection pool (so a network change can flush every stale socket at once),
    // but use stream-friendly timeouts. VPNs add latency, so connect generously; a live stream that
    // stops sending for 10 s is dead and should be retried instead of hanging forever.
    private val liveClient: OkHttpClient by lazy {
        Net.client.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
    private val vodClient: OkHttpClient by lazy {
        Net.client.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun userAgent(settings: AppSettings): String = settings.userAgent.trim().ifEmpty { Net.USER_AGENT }

    /**
     * Drop every pooled connection. After Wi-Fi or a VPN (re)connects or switches server the old
     * sockets are dead but OkHttp doesn't know yet; reusing one would hang until the read timeout.
     * Blocking (closes sockets): call off the main thread.
     */
    fun onNetworkChanged() {
        runCatching { Net.client.connectionPool.evictAll() }
    }

    // ---- Player ----

    /**
     * ExoPlayer tuned for IPTV:
     *  - FFmpeg audio (DTS/AC3/E-AC3/TrueHD) decoded on-device so it works over Bluetooth,
     *    or platform-first when passthrough to an HDMI receiver is wanted.
     *  - MPEG-TS flags that cope with the sloppy streams many providers send.
     *  - Falls back to another decoder instead of failing.
     */
    fun build(ctx: Context, settings: AppSettings): ExoPlayer = build(ctx, settings, live = false)

    fun build(ctx: Context, settings: AppSettings, live: Boolean): ExoPlayer =
        build(ctx, settings, if (live) Mode.LIVE else Mode.VOD, null)

    @OptIn(UnstableApi::class)
    fun build(ctx: Context, settings: AppSettings, mode: Mode, stats: StreamStats?): ExoPlayer {
        val renderers = DefaultRenderersFactory(ctx)
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector(videoCodecSelector(settings.decoderMode))
            .setExtensionRendererMode(
                if (settings.audioPassthrough) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER,
            )

        val http = OkHttpDataSource.Factory(if (mode == Mode.VOD) vodClient else liveClient)
            .setUserAgent(userAgent(settings))
            .setTransferListener(stats)
        val dataSource = DefaultDataSource.Factory(ctx, http)
        val extractors = DefaultExtractorsFactory().setTsExtractorFlags(
            DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS or DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES,
        )
        val mediaSources = DefaultMediaSourceFactory(dataSource, extractors)
            .setLoadErrorHandlingPolicy(IptvLoadErrorPolicy(mode))

        val player = ExoPlayer.Builder(ctx, renderers)
            .setMediaSourceFactory(mediaSources)
            .setLoadControl(loadControl(ctx, mode, settings.bufferPreset))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                // Multi-view tiles must not fight over audio focus: each new tile would pause the others.
                mode != Mode.TILE,
            )
            .setHandleAudioBecomingNoisy(mode != Mode.TILE)
            .build()

        // API 30+: let the platform switch refresh rate when it can do so without a blank screen.
        // Full HDMI mode switching (Fire TV, older APIs) is done by DisplayModeMatcher in the player screen.
        player.setVideoChangeFrameRateStrategy(
            if (settings.frameRateMatching && mode != Mode.TILE) C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
            else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF,
        )
        if (mode == Mode.TILE) {
            // Adaptive (HLS) channels: no point decoding 1080p/4K into a quarter of the screen.
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setMaxVideoSize(1280, 720).build()
        }
        stats?.let { player.addAnalyticsListener(it) }
        return player
    }

    @OptIn(UnstableApi::class)
    private fun loadControl(ctx: Context, mode: Mode, preset: String): DefaultLoadControl {
        val b = buffers(mode, preset)
        // Buffers live on the Java heap: keep the byte cap well under it (Fire TV Stick Lite has ~1 GB RAM).
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val heapMb = am?.largeMemoryClass ?: 192
        var cap = (heapMb.toLong() * MB * 35 / 100)
        if (am?.isLowRamDevice == true) cap /= 2
        if (mode == Mode.TILE) cap /= 4
        val bytes = minOf(b.bytes.toLong(), cap).toInt().coerceAtLeast(4 * MB)
        return DefaultLoadControl.Builder()
            .setBufferDurationsMs(b.minMs, b.maxMs, b.startMs, b.rebufferMs)
            .setTargetBufferBytes(bytes)
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(b.backMs, false)
            .build()
    }

    /**
     * Video decoder order. Audio is left to the default (+ FFmpeg extension) order.
     *  - auto: platform order (hardware first on every Fire TV), software MediaCodec as fallback.
     *  - hardware: hardware decoders only (a silent fallback to software decoding is the classic
     *    cause of 1080p lag on a Fire Stick; with this a failing stream moves to the next source instead).
     *    If the device has no hardware decoder for a format at all, everything is allowed.
     *  - software: software decoders first (fixes some broken streams/firmware), hardware after.
     */
    @OptIn(UnstableApi::class)
    private fun videoCodecSelector(decoderMode: String): MediaCodecSelector =
        MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
            val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
            if (!MimeTypes.isVideo(mimeType) || all.size < 2) {
                all
            } else {
                when (decoderMode) {
                    "hardware" -> all.filter { it.hardwareAccelerated && !it.softwareOnly }.ifEmpty { all }
                    "software" -> all.sortedBy { if (it.softwareOnly) 0 else 1 }
                    else -> all
                }
            }
        }

    // ---- Media items & URLs ----

    fun mediaItem(url: String): MediaItem = mediaItem(url, live = false, preset = "balanced")

    fun mediaItem(url: String, live: Boolean, preset: String): MediaItem = MediaItem.Builder().setUri(url).apply {
        if (isHls(url)) {
            setMimeType(MimeTypes.APPLICATION_M3U8)
            if (live) {
                // Sit a safe distance behind the live edge instead of stalling right at it.
                setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(liveOffsetMs(preset)).build())
            }
        }
    }.build()

    fun isHls(url: String): Boolean = url.contains("m3u8", ignoreCase = true)

    private val XTREAM_LIVE = Regex("""^(.+/live/[^/]+/[^/]+/\d+)\.(ts|m3u8)(\?.*)?$""", RegexOption.IGNORE_CASE)

    /** Xtream live URL in the format chosen in Settings (works without reloading the playlist). Other URLs unchanged. */
    fun liveUrlFor(url: String, liveFormat: String): String {
        val m = XTREAM_LIVE.matchEntire(url) ?: return url
        val ext = if (liveFormat == "m3u8") "m3u8" else "ts"
        return m.groupValues[1] + "." + ext + m.groupValues[3]
    }

    /** The same Xtream live channel in the other format (ts ↔ m3u8), or null if not an Xtream live URL. */
    fun alternateLiveUrl(url: String): String? {
        val m = XTREAM_LIVE.matchEntire(url) ?: return null
        val other = if (m.groupValues[2].equals("ts", ignoreCase = true)) "m3u8" else "ts"
        return m.groupValues[1] + "." + other + m.groupValues[3]
    }

    /** "English · 5.1 · DTS" */
    fun describe(f: Format): String {
        val parts = ArrayList<String>()
        val lang = f.language?.takeIf { it != "und" }?.let { Locale(it).displayLanguage.replaceFirstChar { c -> c.uppercase() } }
        parts += f.label ?: lang ?: "Unknown"
        if (f.label != null && lang != null && !f.label!!.contains(lang, true)) parts += lang
        val ch = when (f.channelCount) {
            1 -> "Mono"
            2 -> "Stereo"
            6 -> "5.1"
            8 -> "7.1"
            else -> null
        }
        if (ch != null) parts += ch
        val mime = f.sampleMimeType ?: ""
        when {
            mime.contains("eac3", true) -> parts += "Dolby Digital+"
            mime.contains("ac3", true) -> parts += "Dolby Digital"
            mime.contains("dts", true) -> parts += "DTS"
            mime.contains("true-hd", true) || mime.contains("truehd", true) -> parts += "TrueHD"
            mime.contains("subrip", true) -> parts += "SRT"
            mime.contains("pgs", true) -> parts += "PGS"
        }
        return parts.joinToString(" · ")
    }
}
