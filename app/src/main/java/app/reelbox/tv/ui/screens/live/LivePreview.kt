package app.reelbox.tv.ui.screens.live

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.reelbox.tv.Graph
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.Catchup
import app.reelbox.tv.data.Programme
import app.reelbox.tv.net.VpnGate
import app.reelbox.tv.player.LiveHandoff
import app.reelbox.tv.player.PlayerFactory
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.GoldTokens
import app.reelbox.tv.ui.TabularNumbers
import app.reelbox.tv.ui.components.QualityBadge
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private enum class PreviewStatus { IDLE, LOADING, PLAYING, ERROR, BLOCKED }

/** What the preview is playing: all sources of one channel, best first. */
private class PreviewTarget(val key: String, val urls: List<String>) {
    var index = 0
    var reconnects = 0
    /** Dead-channel detection: outcome already reported for this preview. */
    var reported = false
}

/**
 * TiviMate-style preview window + programme details for the focused channel.
 *
 * One ExoPlayer for the lifetime of the Live tab, reused for every channel (setMediaItem + prepare).
 * A stream only starts after focus has rested [PREVIEW_DWELL_MS] and the list has stopped scrolling,
 * so holding Down doesn't open dozens of connections. It starts muted and gets sound once the picture
 * is up. Stopped when the app goes to the background, released when the tab leaves composition
 * (which includes going full screen: the player screen replaces the main screen).
 *
 * Back from full screen: the full-screen player is handed over still playing ([LiveHandoff]) and used
 * here instead of a new one, so the channel carries on without reconnecting. While the retraction
 * overlay shows its picture over this window, our own view stays detached (one surface per player); it
 * takes the picture back as soon as the preview changes stream, stops, fails, or the overlay goes.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun LivePreviewPane(
    ctrl: LiveController,
    vm: AppViewModel,
    clock: State<Long>,
    guide: Map<String, List<Programme>>,
    numbers: Map<String, Int>,
    isListScrolling: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val settings = remember { Graph.store.state.value.settings }
    // The stream just watched full screen, still playing (null when there's none or it can't carry on).
    val handed = remember { LiveHandoff.take() }
    val exo = remember {
        // Multi-view tile profile: small buffers and byte cap, no display-mode switching. Right for a
        // 270dp preview on a 1 GB stick, and it starts fast.
        handed?.player ?: PlayerFactory.build(ctx, settings, PlayerFactory.Mode.TILE, null).apply { volume = 0f }
    }
    var status by remember { mutableStateOf(PreviewStatus.IDLE) }
    val target = remember { arrayOfNulls<PreviewTarget>(1) }
    /** False while the retraction overlay still shows the handed-over picture (one surface per player). */
    var attachVideo by remember { mutableStateOf(handed == null) }

    /** Our view shows the picture from now on; the overlay goes (a stream change hides the switch). */
    fun reclaimVideo() {
        if (attachVideo) return
        attachVideo = true
        LiveHandoff.finish(exo)
    }

    fun startUrl(t: PreviewTarget) {
        reclaimVideo()
        exo.setMediaItem(PlayerFactory.mediaItem(t.urls[t.index], live = true, preset = "low"))
        exo.prepare()
        exo.playWhenReady = true
        status = PreviewStatus.LOADING
    }

    fun start(ch: CatalogItem) {
        reclaimVideo()
        val t = PreviewTarget(ch.key, vm.ordered(ch.variants).map { PlayerFactory.liveUrlFor(it.url, settings.liveFormat) })
        target[0] = t
        ctrl.previewKey = ch.key
        exo.volume = 0f
        // Playback wins over a manual "Check this group" (one provider connection at a time).
        Graph.health.stopCheck("Stopped: playback started.")
        if (t.urls.any { VpnGate.isNetworkUrl(it) } && !VpnGate.canPlay()) {
            // Same rule as full screen: "Only play when VPN is on".
            exo.stop()
            status = PreviewStatus.BLOCKED
            return
        }
        if (t.urls.isEmpty()) {
            exo.stop()
            status = PreviewStatus.ERROR
            return
        }
        startUrl(t)
    }

    DisposableEffect(exo) {
        ctrl.previewPlayer = exo
        if (handed != null) {
            // Carry on with the handed-over stream: same channel, same source, no prepare.
            val ch = Graph.catalog.catalog.value.byKey[handed.key]
            val urls = ch?.let { c -> vm.ordered(c.variants).map { PlayerFactory.liveUrlFor(it.url, settings.liveFormat) } }.orEmpty()
            val all = if (handed.url in urls) urls else listOf(handed.url) + urls
            target[0] = PreviewTarget(handed.key, all).apply { index = all.indexOf(handed.url).coerceAtLeast(0) }
            ctrl.previewKey = handed.key
            if (ch != null) ctrl.previewTarget = ch
            status = if (exo.playbackState == Player.STATE_READY) PreviewStatus.PLAYING else PreviewStatus.LOADING
        }
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                // Stopped from anywhere (full screen, group check, app in background): our view takes the picture.
                if (playbackState == Player.STATE_IDLE) reclaimVideo()
                when (playbackState) {
                    Player.STATE_READY -> status = PreviewStatus.PLAYING
                    Player.STATE_BUFFERING -> if (status != PreviewStatus.PLAYING) status = PreviewStatus.LOADING
                    Player.STATE_ENDED -> {
                        // Live streams "end" when the provider drops the connection: reconnect a few times.
                        val t = target[0]
                        if (t != null && t.reconnects < 3) { t.reconnects++; startUrl(t) } else status = PreviewStatus.IDLE
                    }
                    else -> Unit
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                reclaimVideo()
                val t = target[0]
                if (t != null && t.index + 1 < t.urls.size) {
                    t.index++
                    startUrl(t)
                } else {
                    status = PreviewStatus.ERROR
                    // Every source failed: one strike for this channel (Live TV hides channels that keep failing).
                    if (t != null && !t.reported) {
                        t.reported = true
                        Graph.health.recordFailure(t.key, (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: 0)
                    }
                }
            }
        }
        exo.addListener(listener)
        onDispose {
            exo.removeListener(listener)
            if (ctrl.previewPlayer === exo) ctrl.previewPlayer = null
            LiveHandoff.finish(exo) // drop a retraction overlay still showing this player
            exo.release()
        }
    }

    // Pause (stop, it's live) when the app leaves the screen; restart at the live edge when it's back.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, exo) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    exo.stop()
                    status = PreviewStatus.IDLE
                }
                Lifecycle.Event.ON_START -> {
                    val t = target[0]
                    if (t != null && t.urls.isNotEmpty() && exo.playbackState == Player.STATE_IDLE &&
                        (VpnGate.canPlay() || t.urls.none { VpnGate.isNetworkUrl(it) })
                    ) {
                        exo.volume = 0f
                        startUrl(t)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Handed-over stream: whenever the overlay goes away by itself (left Live TV, never found this
    // window…), our view takes the picture.
    if (handed != null) {
        LaunchedEffect(exo) {
            snapshotFlow { LiveHandoff.display === exo }.first { !it }
            attachVideo = true
        }
    }

    // Play only the channel picked with OK (or the one you came back from full screen / typed the number of);
    // just moving over channels never starts a stream. Starts muted, sound comes in once it's playing.
    @Suppress("UNUSED_VARIABLE") val scrolling = rememberUpdatedState(isListScrolling)
    val focused = ctrl.focused
    val wanted = ctrl.previewTarget ?: focused?.takeIf { it.key == ctrl.instantKey }
    LaunchedEffect(wanted?.key, ctrl.previewNonce) {
        val ch = wanted ?: return@LaunchedEffect
        val alreadyOn = ch.key == ctrl.previewKey && status != PreviewStatus.ERROR && exo.playbackState != Player.STATE_IDLE
        if (!alreadyOn) {
            ctrl.instantKey = null
            ctrl.previewTarget = ch
            start(ch)
        }
        if (status == PreviewStatus.BLOCKED) return@LaunchedEffect
        snapshotFlow { status }.first { it == PreviewStatus.PLAYING }
        delay(UNMUTE_AFTER_MS)
        exo.volume = 1f
    }

    // Played 10 s in the preview: the channel works, clear any offline mark.
    LaunchedEffect(status) {
        if (status != PreviewStatus.PLAYING) return@LaunchedEffect
        val t = target[0] ?: return@LaunchedEffect
        delay(10_000)
        if (target[0] === t && !t.reported && exo.isPlaying) {
            t.reported = true
            Graph.health.recordSuccess(t.key)
        }
    }

    Row(modifier) {
      Box(Modifier.width(PREVIEW_WIDTH)) {
        // The picture sits in a soft rounded frame, like a small screen on a dark wall. (The video surface
        // itself can't be clipped cheaply, so the frame does the rounding.)
        Box(
            Modifier.fillMaxWidth()
                .background(GoldTokens.Raised, GoldTokens.ShapeM)
                .border(1.dp, GoldTokens.LineStrong, GoldTokens.ShapeM)
                .padding(4.dp),
        ) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)
                    // Where Back from full screen shrinks the picture to.
                    .onGloballyPositioned { LiveHandoff.previewBounds = it.boundsInRoot() },
            ) {
                AndroidView(
                    factory = { c ->
                        PlayerView(c).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                            setKeepContentOnPlayerReset(true)
                            setShutterBackgroundColor(android.graphics.Color.BLACK)
                            isFocusable = false
                            isFocusableInTouchMode = false
                            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                            keepScreenOn = true
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    update = { v -> if (attachVideo && v.player !== exo) v.player = exo },
                )
                val overlay = when {
                    status == PreviewStatus.BLOCKED -> "VPN required"
                    status == PreviewStatus.ERROR -> "Preview unavailable"
                    ctrl.previewKey == null -> "Press OK to preview · OK again for full screen"
                    else -> null
                }
                if (overlay != null) {
                    Text(overlay, Modifier.align(Alignment.Center), color = GoldTokens.TextFaint, fontSize = 13.sp)
                }
            }
        }
      }
      Column(Modifier.weight(1f).fillMaxHeight().padding(start = 14.dp)) {
        ProgrammeDetails(focused, clock, guide, numbers)
      }
    }
}

/** Width of the picture at the top of Live TV (16:9, so about 170dp high). */
internal val PREVIEW_WIDTH = 296.dp

@Composable
private fun ProgrammeDetails(ch: CatalogItem?, clock: State<Long>, guide: Map<String, List<Programme>>, numbers: Map<String, Int>) {
    val now = clock.value
    val dead by Graph.health.dead.collectAsState()
    // `guide` is a key only: a new guide map means new programmes.
    val (cur, next) = remember(ch?.key, guide, now) {
        if (ch == null) Pair<Programme?, Programme?>(null, null) else Graph.epg.nowAndNext(ch.key, now)
    }
    // What's on later on this channel (the TV guide, folded into Live TV).
    val upcoming = remember(ch?.key, guide, now / 300_000L) {
        if (ch == null) emptyList() else Graph.epg.programmesBetween(ch.key, now, now + 12 * 3_600_000L).filter { it.start > now }.take(5)
    }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (ch == null) {
                Text("Move to a channel to see what's on. OK = preview, OK again = full screen.", color = GoldTokens.TextFaint, fontSize = 13.sp)
                return@Column
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChannelLogo(ch.poster, Modifier.width(48.dp).height(28.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        listOfNotNull(numbers[ch.key]?.toString(), ch.title).joinToString("  "),
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = GoldTokens.TextHi,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        QualityBadge(ch.bestQuality)
                        if (Catchup.supported(ch)) {
                            CatchupBadge()
                            Text("${ch.archiveDays}d", fontSize = 11.sp, color = Color(0xFF6AE08A))
                        }
                        if (ch.key in dead) OfflineTag()
                        if (ch.variants.size > 1) Text("${ch.variants.size} sources", fontSize = 11.sp, color = GoldTokens.TextFaint)
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            if (cur != null) {
                Text(
                    cur.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp,
                    color = GoldTokens.TextHi, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val left = ((cur.stop - now) / 60_000L).coerceAtLeast(0L)
                Text(
                    "${timeText(cur.start)} – ${timeText(cur.stop)}  ·  $left min left",
                    color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, maxLines = 1, style = TabularNumbers,
                )
                ProgressLine(cur, clock, Modifier.padding(vertical = 3.dp).fillMaxWidth().height(3.dp).clip(GoldTokens.Pill))
                val desc = cur.desc
                if (!desc.isNullOrBlank()) {
                    Text(desc, color = GoldTokens.TextDim, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Text("No programme information for this channel", color = GoldTokens.TextFaint, fontSize = 13.sp)
            }
        }
        Column(Modifier.weight(1f).padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row {
                Text("COMING UP", Modifier.weight(1f), color = GoldTokens.TextFaint, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                Text(timeText(now), color = GoldTokens.TextHi.copy(alpha = 0.85f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = TabularNumbers)
            }
            val list = if (upcoming.isNotEmpty()) upcoming else listOfNotNull(next)
            if (ch != null && list.isEmpty()) Text("Nothing listed", color = GoldTokens.TextFaint, fontSize = 12.sp)
            list.forEach { pr ->
                Row {
                    Text(timeText(pr.start), Modifier.width(58.dp), color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, maxLines = 1, style = TabularNumbers)
                    Text(pr.title, Modifier.weight(1f), color = GoldTokens.TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
