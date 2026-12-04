package app.reelbox.tv.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * Retry rules for IPTV providers and VPNs.
 *
 * Live: retry network errors fast (250 ms → 2 s), a handful of times, so a VPN hiccup or a dropped
 * socket is fixed before the buffer runs dry. HTTP errors (403 "max connections" right after a
 * zap, 5xx while the panel restarts a channel) get a slightly longer pause so the server can
 * release the previous connection.
 * VOD: fewer, slower retries — there is a big buffer to play from meanwhile.
 *
 * Errors that can never succeed by retrying (parse errors, file not found…) keep the default
 * "don't retry" answer. Once retries run out the player reports an error and the player screen's
 * self-heal takes over (reconnect → next source), which is bounded too.
 */
@OptIn(UnstableApi::class)
class IptvLoadErrorPolicy(private val mode: PlayerFactory.Mode) : DefaultLoadErrorHandlingPolicy() {

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val base = super.getRetryDelayMsFor(loadErrorInfo)
        if (base == C.TIME_UNSET) return base
        val n = loadErrorInfo.errorCount.coerceAtLeast(1)
        val http = loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException
        // Channel/file gone: retrying can't help, fail fast so the next source is tried.
        if (http != null && (http.responseCode == 404 || http.responseCode == 410)) return C.TIME_UNSET
        val isHttpStatus = http != null
        return when (mode) {
            PlayerFactory.Mode.VOD -> minOf(n * 1_000L, 5_000L)
            else ->
                if (isHttpStatus) minOf(n * 750L, 3_000L)
                else when (n) {
                    1 -> 250L
                    2 -> 500L
                    3 -> 1_000L
                    else -> 2_000L
                }
        }
    }

    override fun getMinimumLoadableRetryCount(dataType: Int): Int = when (mode) {
        // Live: ~8 s of fast retries (250 ms → 2 s), about the stall watchdog's patience.
        PlayerFactory.Mode.LIVE -> 6
        PlayerFactory.Mode.TILE -> 4
        PlayerFactory.Mode.VOD -> 8
    }
}
