package app.reelbox.tv.player

import android.os.Build
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import app.reelbox.tv.net.NetworkMonitor
import app.reelbox.tv.net.VpnGate
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Per-player counters for the stats overlay.
 * - Network bytes are counted on the HTTP layer (TransferListener), which also works for endless
 *   MPEG-TS live streams where ExoPlayer's bandwidth meter never produces an estimate.
 * - Dropped frames, bandwidth estimate and decoder name come from AnalyticsListener.
 */
@OptIn(UnstableApi::class)
class StreamStats : AnalyticsListener, TransferListener {
    private val bytes = AtomicLong()

    @Volatile var dropped: Long = 0L
        private set
    @Volatile var bandwidthEstimate: Long = 0L
        private set
    @Volatile var decoderName: String? = null
        private set

    fun totalBytes(): Long = bytes.get()

    // ---- TransferListener (loader threads) ----
    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        if (isNetwork) bytes.addAndGet(bytesTransferred.toLong())
    }
    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    // ---- AnalyticsListener (application thread) ----
    override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
        dropped += droppedFrames
    }

    override fun onBandwidthEstimate(eventTime: AnalyticsListener.EventTime, totalLoadTimeMs: Int, totalBytesLoaded: Long, bitrateEstimate: Long) {
        bandwidthEstimate = bitrateEstimate
    }

    override fun onVideoDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        this.decoderName = decoderName
    }
}

/** Small corner overlay: resolution, fps, bitrate, buffer, dropped frames, VPN, reconnects. */
@OptIn(UnstableApi::class)
@Composable
fun StreamStatsOverlay(player: ExoPlayer, stats: StreamStats, reconnects: Int, modifier: Modifier = Modifier) {
    var lines by remember { mutableStateOf(listOf("Collecting stats…")) }
    val vpn by VpnGate.vpnActive.collectAsState()
    val onlineFlag by NetworkMonitor.online.collectAsState()
    // API 22 (old Fire OS): NetworkMonitor can't see the network, so never show "offline" there.
    val online = onlineFlag || Build.VERSION.SDK_INT < Build.VERSION_CODES.M

    LaunchedEffect(player, stats) {
        var lastBytes = stats.totalBytes()
        var lastAt = SystemClock.elapsedRealtime()
        var lastFrames = -1
        while (true) {
            delay(1_000)
            val now = SystemClock.elapsedRealtime()
            val dt = (now - lastAt).coerceAtLeast(1L)
            val b = stats.totalBytes()
            val inBps = (b - lastBytes).coerceAtLeast(0L) * 8_000L / dt
            lastBytes = b
            lastAt = now

            val f = player.videoFormat
            val size = player.videoSize
            val res = if (size.width > 0 && size.height > 0) "${size.width}×${size.height}" else f?.let { "${it.width}×${it.height}" } ?: "—"

            // Measured fps = frames actually drawn per second (works even when the stream doesn't declare one).
            var measuredFps: Int? = null
            val counters = player.videoDecoderCounters
            if (counters != null) {
                counters.ensureUpdated()
                val frames = counters.renderedOutputBufferCount
                if (lastFrames in 0..frames) measuredFps = ((frames - lastFrames) * 1000L / dt).toInt()
                lastFrames = frames
            } else {
                lastFrames = -1
            }
            val declaredFps = f?.frameRate?.takeIf { it > 0f }
            val fps = listOfNotNull(
                declaredFps?.let { String.format(Locale.US, "%.2f", it).trimEnd('0').trimEnd('.') + " fps" },
                measuredFps?.let { "$it shown/s" },
            ).joinToString(" · ").ifEmpty { "—" }

            val codec = listOfNotNull(
                f?.sampleMimeType?.substringAfter('/'),
                stats.decoderName?.let { if (it.startsWith("OMX.google") || it.startsWith("c2.android")) "software" else "hardware" },
            ).joinToString(" · ")

            val declaredRate = f?.bitrate?.takeIf { it > 0 }?.toLong()
            lines = listOfNotNull(
                "Video   $res  ·  $fps",
                codec.takeIf { it.isNotEmpty() }?.let { "Codec   $it" },
                "Bitrate ${declaredRate?.let { mbps(it) + " (stream)  ·  " } ?: ""}${mbps(inBps)} in",
                stats.bandwidthEstimate.takeIf { it > 0 }?.let { "Network ~${mbps(it)} available" },
                "Buffer  ${String.format(Locale.US, "%.1f", player.totalBufferedDuration / 1000.0)} s ahead",
                "Dropped ${stats.dropped} frames",
            )
        }
    }

    Column(
        modifier.background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        val style = Modifier
        lines.forEach { Text(it, style, color = Color.White, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
        Text(
            "Net     " + (if (!online) "offline" else if (vpn) "VPN on" else "VPN off") + "  ·  reconnects $reconnects",
            style, color = if (!online) Color(0xFFFF8A80) else Color.White, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
        )
    }
}

private fun mbps(bps: Long): String =
    if (bps >= 1_000_000) String.format(Locale.US, "%.1f Mbps", bps / 1_000_000.0)
    else String.format(Locale.US, "%d kbps", bps / 1_000)
