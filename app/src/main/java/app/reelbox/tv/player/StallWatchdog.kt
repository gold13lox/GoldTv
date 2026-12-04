package app.reelbox.tv.player

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

/**
 * Notices when playback is stuck and decides how hard to push to recover. Pure bookkeeping:
 * the player screen calls [check] about once a second and acts on [nextStep].
 *
 * Stuck means: buffering longer than the preset allows, the position not moving while "playing",
 * or the picture frozen (no new video frames drawn) while the sound carries on.
 *
 * Recovery ladder (bounded, never loops forever):
 *  1. silent reconnect of the same source (a few times),
 *  2. switch to the next source / other format,
 *  3. give up with a message once [maxHeals] reconnects happened without a healthy stretch.
 * [HEALTHY_MS] of smooth playback resets the ladder.
 */
class StallWatchdog(private val live: Boolean, preset: String) {

    enum class Action { RECONNECT, SWITCH_SOURCE, GIVE_UP }

    private val stallMs = PlayerFactory.stallTimeoutMs(preset, live)
    /** The first start of a stream (connect + probe + initial buffer) gets extra time. */
    private val firstStartMs = stallMs + if (live) 7_000L else 15_000L
    private val frozenMs = if (live) 6_000L else 10_000L
    private val perSource = if (live) (when (preset) { "low" -> 2; "max" -> 4; else -> 3 }) else 3
    private val maxHeals = if (live) 12 else 8

    var totalReconnects = 0
        private set

    private var attempts = 0
    private var sinceHealthy = 0
    private var lastState = Player.STATE_IDLE
    private var bufferingSince = 0L
    private var everReady = false
    private var lastPos = Long.MIN_VALUE
    private var lastPosAt = 0L
    private var lastFrames = -1
    private var lastFramesAt = 0L
    private var healthySince = 0L
    private val behindLive = ArrayDeque<Long>()

    /** A stream was (re)loaded: start timing from scratch, keep the escalation history. */
    fun onLoad(now: Long) {
        lastState = Player.STATE_IDLE
        bufferingSince = now
        everReady = false
        lastPos = Long.MIN_VALUE
        lastPosAt = now
        lastFrames = -1
        lastFramesAt = now
        healthySince = 0L
    }

    /** New channel / episode picked by the user, or the network came back: forget past failures. */
    fun forgive(now: Long) {
        attempts = 0
        sinceHealthy = 0
        behindLive.clear()
        onLoad(now)
    }

    /** Returns why playback looks stuck, or null if it's fine. */
    @OptIn(UnstableApi::class)
    fun check(player: ExoPlayer, now: Long): String? {
        val state = player.playbackState
        var stuck: String? = null
        if (!player.playWhenReady) {
            // Paused by the user: nothing to watch; restart the clocks when playback resumes.
            bufferingSince = now
            lastPosAt = now
            lastFramesAt = now
            healthySince = 0L
        } else when (state) {
            Player.STATE_BUFFERING -> {
                if (lastState != Player.STATE_BUFFERING) bufferingSince = now
                healthySince = 0L
                val limit = if (everReady) stallMs else firstStartMs
                if (now - bufferingSince > limit) stuck = if (everReady) "Stream stalled" else "Stream not starting"
            }
            Player.STATE_READY -> {
                everReady = true
                if (lastState != Player.STATE_READY) {
                    lastPos = Long.MIN_VALUE; lastPosAt = now
                    lastFrames = -1; lastFramesAt = now
                }
                if (player.isPlaying) {
                    val pos = player.currentPosition
                    if (pos != lastPos) { lastPos = pos; lastPosAt = now } else if (now - lastPosAt > frozenMs) stuck = "Stream frozen"

                    // Picture frozen while the sound goes on: no new frames drawn. Only once real video
                    // has been flowing (radio channels often send one still image and nothing else).
                    val counters = player.videoDecoderCounters
                    if (stuck == null && counters != null && player.videoFormat != null) {
                        counters.ensureUpdated()
                        val frames = counters.renderedOutputBufferCount
                        if (frames != lastFrames) {
                            lastFrames = frames
                            lastFramesAt = now
                        } else if (frames >= MIN_FRAMES_FOR_FREEZE_CHECK && now - lastFramesAt > frozenMs) {
                            stuck = "Picture frozen"
                        }
                    }

                    if (stuck == null) {
                        if (healthySince == 0L) healthySince = now
                        if (now - healthySince > HEALTHY_MS) { attempts = 0; sinceHealthy = 0 }
                    }
                } else {
                    // Ready but not playing (e.g. audio focus taken by another app): not a stall.
                    lastPosAt = now
                    lastFramesAt = now
                    healthySince = 0L
                }
            }
            else -> Unit
        }
        lastState = state
        return stuck
    }

    /**
     * Something failed or stalled: what to do now. [fatal] = retrying the same URL can't help
     * (decoder can't handle it, HTTP 404 after all retries…), go straight to another source.
     */
    fun nextStep(fatal: Boolean = false): Action {
        totalReconnects++
        sinceHealthy++
        healthySince = 0L
        if (sinceHealthy > maxHeals) return Action.GIVE_UP
        attempts++
        if (fatal || attempts >= perSource) {
            attempts = 0
            return Action.SWITCH_SOURCE
        }
        return Action.RECONNECT
    }

    /** HLS fell behind the live window. True = just jump back to the live edge (cheap); false = too often, escalate. */
    fun noteBehindLiveWindow(now: Long): Boolean {
        behindLive.addLast(now)
        while (behindLive.isNotEmpty() && now - behindLive.first() > 60_000) behindLive.removeFirst()
        if (behindLive.size <= 3) {
            totalReconnects++
            return true
        }
        return false
    }

    private companion object {
        const val HEALTHY_MS = 25_000L
        const val MIN_FRAMES_FOR_FREEZE_CHECK = 50
    }
}
