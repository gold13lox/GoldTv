package app.reelbox.tv.player

import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.reelbox.tv.net.VpnGate
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.GoldTokens
import app.reelbox.tv.ui.Screen
import app.reelbox.tv.ui.Tab
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.max
import kotlin.math.roundToInt

/** Longest we wait for the overlay's surface to show a picture before the full-screen player goes away. */
private const val PARK_MAX_MS = 300L
/** Longest we wait for the Live TV preview window to report where it is. */
private const val BOUNDS_MAX_MS = 700L
/** The shrink itself. */
private const val RETRACT_MS = 260
/** A parked player nobody claimed is released after this. */
private const val EXPIRE_MS = 2_500L

/**
 * Back from full-screen live TV without a reconnect: the full-screen player hands its already-playing
 * ExoPlayer to the Live TV preview instead of releasing it, and [LiveRetractOverlay] shrinks the picture
 * from full screen into the preview window while Live TV fades in behind it.
 *
 * Only one video-surface switch on the way (full screen → overlay, while the full-screen surface still
 * shows its last frame). Several Fire TV models re-create the decoder on every surface change (Media3's
 * setOutputSurface workaround list), which means black until the next keyframe, so after landing the
 * overlay keeps *hosting* the picture right over the preview window ([Phase.HOSTING]). The preview takes
 * the picture into its own view only when it changes stream anyway (other channel, error, stop), where
 * a decoder restart costs nothing visible.
 *
 * Ownership is strict, so a player is never leaked or released twice:
 *  - [begin] parks the player here (PlayerScreen no longer releases it).
 *  - [take] moves it to the preview, which releases it like its own from then on.
 *  - Nobody takes it within [EXPIRE_MS], or the user goes anywhere but Live TV: [cancel] releases it.
 * The overlay only *shows* the player (its own PlayerView); it never owns or releases it.
 *
 * Main thread only.
 */
object LiveHandoff {
    enum class Phase { NONE, PARK, SHRINK, HOSTING }

    class Handed(val player: ExoPlayer, val key: String, val url: String)

    private val main = Handler(Looper.getMainLooper())
    private var parked: ExoPlayer? = null
    private var url: String? = null
    /** The player screen that started the hand-off; the overlay only ever pops that one. */
    private var from: Screen? = null

    /** Channel being handed back (non-null only while a hand-off is in progress). */
    var channelKey: String? = null
        private set

    /** Player the overlay shows; null = no overlay. */
    var display by mutableStateOf<ExoPlayer?>(null)
        private set
    var phase by mutableStateOf(Phase.NONE)
        internal set
    /** The preview window's video box, in root coordinates (reported by the Live TV preview). */
    var previewBounds by mutableStateOf<Rect?>(null)
    /** Where the overlay is shrinking to (set once the bounds are known). */
    internal var target by mutableStateOf<Rect?>(null)
    private val progressState = mutableFloatStateOf(1f)
    /** 0 = full screen … 1 = in the preview window (1 when nothing is animating). Read it in draw/layout. */
    var progress: Float
        get() = progressState.floatValue
        internal set(v) { progressState.floatValue = v }

    private val expire = Runnable { cancel() }

    /** Full screen → Live TV: park [player] (listeners already detached) and start the retraction. */
    fun begin(player: ExoPlayer, key: String, url: String, from: Screen) {
        releaseParked()
        parked = player
        channelKey = key
        this.url = url
        this.from = from
        previewBounds = null
        target = null
        progress = 0f
        display = player
        phase = Phase.PARK
        main.postDelayed(expire, EXPIRE_MS)
    }

    /**
     * The Live TV preview claims the parked player (it owns and releases it from now on).
     * Null when there is none, or it can't carry on (error, stopped, VPN required and down): then
     * the preview starts the channel itself, as before.
     */
    fun take(): Handed? {
        val p = parked ?: return null
        val k = channelKey
        val u = url
        parked = null
        url = null
        main.removeCallbacks(expire)
        val st = p.playbackState
        val usable = k != null && u != null && p.playerError == null &&
            (st == Player.STATE_READY || st == Player.STATE_BUFFERING) &&
            (!VpnGate.isNetworkUrl(u) || VpnGate.canPlay())
        if (!usable) {
            end()
            runCatching { p.release() }
            return null
        }
        return Handed(p, k!!, u!!)
    }

    internal fun isScreen(s: Screen): Boolean = from != null && from === s

    /** The preview takes the picture back (or is going away): drop the overlay if it still shows [player]. */
    fun finish(player: Player) {
        if (display === player) end()
    }

    /** Abort: release a player nobody claimed and drop the overlay. Safe to call any time. */
    fun cancel() {
        end()
        releaseParked()
    }

    private fun end() {
        display = null
        phase = Phase.NONE
        channelKey = null
        from = null
        target = null
        progress = 1f
    }

    private fun releaseParked() {
        main.removeCallbacks(expire)
        val p = parked ?: return
        parked = null
        url = null
        runCatching { p.release() }
    }
}

/**
 * Drawn over every screen (see ReelboxApp). Shows the handed-off live picture, shrinks it into the
 * Live TV preview window and then stays there, exactly over it, until the preview takes the picture
 * back. Layout-only animation (the video is a SurfaceView, which can't be scaled or clipped cheaply):
 * the box is re-laid out each frame, the rounded frame grows around it, and a black scrim fades away
 * so the Live TV panels come up behind it.
 */
@Composable
fun LiveRetractOverlay(vm: AppViewModel) {
    val p = LiveHandoff.display ?: return
    key(p) { RetractLayer(vm, p) }
}

@OptIn(UnstableApi::class)
@Composable
private fun RetractLayer(vm: AppViewModel, player: ExoPlayer) {
    val density = LocalDensity.current
    val framePad = with(density) { 4.dp.toPx() }
    val frameRadius = with(density) { GoldTokens.RadiusM.toPx() }
    val hairline = with(density) { 1.dp.toPx() }
    val viewRef = remember { arrayOfNulls<PlayerView>(1) }
    var framed by remember { mutableStateOf(false) }

    // Our surface has a picture: listen before the surface exists (the listener is added at apply time).
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onRenderedFirstFrame() { framed = true }
        }
        player.addListener(l)
        onDispose {
            runCatching { player.removeListener(l) }
            // Detach the view; only clears the video surface if it is still ours (the preview's wins).
            runCatching { viewRef[0]?.player = null }
            viewRef[0] = null
        }
    }

    // Anywhere but Live TV once the player screen is gone (OK again, phone remote, tab change…): drop out.
    val away = LiveHandoff.phase != LiveHandoff.Phase.PARK && (vm.current !is Screen.Main || vm.tab != Tab.LIVE)
    LaunchedEffect(away) { if (away) LiveHandoff.cancel() }

    LaunchedEffect(player) {
        // 1. Full size over the player screen until our surface shows the picture (usually 1–3 frames),
        //    so the old surface never leaves a black gap.
        withTimeoutOrNull(PARK_MAX_MS) { snapshotFlow { framed }.first { it } }
        val cur = vm.current
        if (!LiveHandoff.isScreen(cur)) { LiveHandoff.cancel(); return@LaunchedEffect }
        LiveHandoff.phase = LiveHandoff.Phase.SHRINK
        vm.pop()
        // 2. Wait for the preview window to be laid out.
        val to = withTimeoutOrNull(BOUNDS_MAX_MS) { snapshotFlow { LiveHandoff.previewBounds }.filterNotNull().first() }
        // 3. Shrink into it.
        if (to != null) {
            LiveHandoff.target = to
            val anim = Animatable(0f)
            anim.animateTo(1f, tween(durationMillis = RETRACT_MS, easing = FastOutSlowInEasing)) {
                LiveHandoff.progress = value
            }
        }
        LiveHandoff.progress = 1f
        if (to == null) {
            // Never saw the preview window: don't sit full screen over Live TV, give the picture to the preview.
            LiveHandoff.cancel()
            return@LaunchedEffect
        }
        // 4. Keep showing the picture right over the preview until it takes it back (LiveHandoff.finish).
        LiveHandoff.phase = LiveHandoff.Phase.HOSTING
    }

    Box(Modifier.fillMaxSize()) {
        // Black at first (the full-screen picture covers it), fading out so Live TV comes up behind.
        Box(
            Modifier.fillMaxSize().drawBehind {
                val a = 1f - LiveHandoff.progress
                if (a > 0f) drawRect(Color.Black, alpha = a)
            },
        )
        Layout(
            content = {
                // The preview window's frame (Raised fill, hairline, rounded) grows in around the picture.
                Box(
                    Modifier.drawBehind {
                        val t = LiveHandoff.progress
                        // Landed: the preview's own identical frame is right underneath.
                        if (t <= 0f || t >= 1f) return@drawBehind
                        val r = CornerRadius(frameRadius * t)
                        drawRoundRect(GoldTokens.Raised, cornerRadius = r, alpha = t)
                        drawRoundRect(
                            GoldTokens.LineStrong, topLeft = Offset(hairline / 2, hairline / 2),
                            size = Size(size.width - hairline, size.height - hairline),
                            cornerRadius = r, style = Stroke(hairline), alpha = t,
                        )
                    },
                )
                AndroidView(
                    factory = { c ->
                        PlayerView(c).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            // Transparent shutter: until our surface has a frame, the full-screen one shows through.
                            setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                            setKeepContentOnPlayerReset(true)
                            isFocusable = false
                            isFocusableInTouchMode = false
                            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                            this.player = player
                            viewRef[0] = this
                        }
                    },
                    // No spinner while it moves; once it hosts the preview, buffering shows like the preview's own.
                    update = { v ->
                        v.setShowBuffering(
                            if (LiveHandoff.phase == LiveHandoff.Phase.HOSTING) PlayerView.SHOW_BUFFERING_WHEN_PLAYING
                            else PlayerView.SHOW_BUFFERING_NEVER,
                        )
                    },
                )
            },
            modifier = Modifier.fillMaxSize(),
        ) { measurables, c ->
            val t = LiveHandoff.progress
            val w = c.maxWidth.toFloat()
            val h = c.maxHeight.toFloat()
            // Hosting: follow the preview window if its layout ever moves.
            val live = if (LiveHandoff.phase == LiveHandoff.Phase.HOSTING) LiveHandoff.previewBounds else null
            val to = live ?: LiveHandoff.target ?: Rect(0f, 0f, w, h)
            val left = mix(0f, to.left, t)
            val top = mix(0f, to.top, t)
            val right = mix(w, to.right, t)
            val bottom = mix(h, to.bottom, t)
            val pad = framePad * t
            val vw = max(1, (right - left).roundToInt())
            val vh = max(1, (bottom - top).roundToInt())
            val fw = max(1, (right - left + 2 * pad).roundToInt())
            val fh = max(1, (bottom - top + 2 * pad).roundToInt())
            val frame = measurables[0].measure(Constraints.fixed(fw, fh))
            val video = measurables[1].measure(Constraints.fixed(vw, vh))
            layout(c.maxWidth, c.maxHeight) {
                frame.place((left - pad).roundToInt(), (top - pad).roundToInt())
                video.place(left.roundToInt(), top.roundToInt())
            }
        }
    }
}

private fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t
