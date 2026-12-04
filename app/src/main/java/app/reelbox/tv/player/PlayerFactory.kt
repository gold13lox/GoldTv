package app.reelbox.tv.player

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
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import app.reelbox.tv.data.AppSettings
import app.reelbox.tv.data.Net
import java.util.Locale

object PlayerFactory {

    /**
     * ExoPlayer tuned for IPTV:
     *  - FFmpeg audio (DTS/AC3/E-AC3/TrueHD) decoded on-device so it works over Bluetooth,
     *    or platform-first when passthrough to an HDMI receiver is wanted.
     *  - MPEG-TS flags that cope with the sloppy streams many providers send.
     *  - Falls back to another decoder instead of failing.
     */
    @OptIn(UnstableApi::class)
    fun build(ctx: Context, settings: AppSettings): ExoPlayer {
        val renderers = DefaultRenderersFactory(ctx)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(
                if (settings.audioPassthrough) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER,
            )
        val http = OkHttpDataSource.Factory(Net.client).setUserAgent(Net.USER_AGENT)
        val dataSource = DefaultDataSource.Factory(ctx, http)
        val extractors = DefaultExtractorsFactory().setTsExtractorFlags(
            DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS or DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES,
        )
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 60_000, 2_000, 4_000)
            .build()
        return ExoPlayer.Builder(ctx, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource, extractors))
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    fun mediaItem(url: String): MediaItem = MediaItem.Builder().setUri(url).apply {
        if (url.contains(".m3u8", ignoreCase = true)) setMimeType(MimeTypes.APPLICATION_M3U8)
    }.build()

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
