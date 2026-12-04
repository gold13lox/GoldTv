package app.reelbox.tv.player

import android.os.Build
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.reelbox.tv.Graph
import app.reelbox.tv.MainActivity
import app.reelbox.tv.net.NetworkMonitor
import app.reelbox.tv.net.VpnGate
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.components.Centered
import app.reelbox.tv.ui.components.Focusable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Up to four live channels at once. The focused tile has the sound; OK opens it full screen.
 * Note: cheap sticks (Fire TV Stick Lite/HD) may only decode 2 HD streams at once.
 */
@OptIn(UnstableApi::class)
@Composable
fun MultiViewScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val state by Graph.store.state.collectAsState()
    val catalog = Graph.catalog.catalog.value
    val channels = remember(state.multiView) { state.multiView.mapNotNull { catalog.byKey[it] }.take(4) }
    if (channels.isEmpty()) return Centered("Add channels from Live TV: hold OK on a channel → Add to multi-view.")

    // Low-memory live preset: small buffers, 720p cap, no audio focus fights (PlayerFactory.Mode.TILE).
    val players = remember(channels) { channels.map { PlayerFactory.build(ctx, state.settings, PlayerFactory.Mode.TILE, null) } }
    val urls = remember(channels) {
        channels.map { ch -> PlayerFactory.liveUrlFor(vm.ordered(ch.variants).first().url, state.settings.liveFormat) }
    }
    var active by remember { mutableIntStateOf(0) }
    var vpnBlocked by remember { mutableStateOf(false) }
    val firstFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    /** (Re)start tile i at the live edge. */
    fun start(i: Int) {
        val p = players[i]
        p.setMediaItem(PlayerFactory.mediaItem(urls[i], live = true, preset = "low"))
        p.prepare()
        p.playWhenReady = true
    }

    DisposableEffect(players) {
        val retries = IntArray(players.size)
        val retryJobs = arrayOfNulls<Job>(players.size)
        val listeners = players.mapIndexed { i, p ->
            object : Player.Listener {
                // A tile that fails reconnects by itself, a few times, with growing pauses.
                override fun onPlayerError(error: PlaybackException) {
                    if (vpnBlocked || retries[i] >= 5) return
                    retries[i]++
                    retryJobs[i]?.cancel()
                    retryJobs[i] = scope.launch {
                        delay(1_500L * retries[i])
                        if (!vpnBlocked) start(i)
                    }
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) retries[i] = 0
                }
            }.also { p.addListener(it) }
        }
        val blocked = VpnGate.blocked.value
        players.forEachIndexed { i, p ->
            p.volume = if (i == 0) 1f else 0f
            if (!blocked) start(i)
        }
        (ctx as? MainActivity)?.keepScreenOn(true)
        onDispose {
            retryJobs.forEach { it?.cancel() }
            players.forEachIndexed { i, p -> p.removeListener(listeners[i]); p.release() }
            (ctx as? MainActivity)?.keepScreenOn(false)
        }
    }

    // "Only play when VPN is on": stop all tiles while the VPN is down, restart when it's back.
    LaunchedEffect(players) {
        VpnGate.blocked.collect { blocked ->
            if (blocked) {
                vpnBlocked = true
                players.forEach { it.stop() }
            } else if (vpnBlocked) {
                vpnBlocked = false
                players.indices.forEach { start(it) }
            }
        }
    }
    // Wi-Fi / VPN came back or switched server: drop dead sockets, restart every tile at the live edge.
    LaunchedEffect(players) {
        NetworkMonitor.changes.collectLatest {
            withContext(Dispatchers.IO) { PlayerFactory.onNetworkChanged() }
            delay(1_200)
            val online = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || NetworkMonitor.online.value
            if (online && !vpnBlocked) players.indices.forEach { start(it) }
        }
    }
    LaunchedEffect(active, players) { players.forEachIndexed { i, p -> p.volume = if (i == active) 1f else 0f } }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    val rows = channels.indices.chunked(2)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { row ->
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { i ->
                        val ch = channels[i]
                        Focusable(
                            onClick = { vm.playLive(ch) },
                            onLongClick = {
                                Graph.store.update { s -> s.copy(multiView = s.multiView - ch.key) }
                                vm.say("Removed ${ch.title}")
                            },
                            onFocused = { active = i },
                            modifier = Modifier.weight(1f).fillMaxSize().then(if (i == 0) Modifier.focusRequester(firstFocus) else Modifier),
                            focusScale = 1f, shape = RoundedCornerShape(6.dp),
                        ) { focused ->
                            Box(Modifier.fillMaxSize().padding(4.dp)) {
                                AndroidView(
                                    factory = { c ->
                                        PlayerView(c).apply {
                                            player = players[i]
                                            useController = false
                                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                            isFocusable = false
                                            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                    // Removing a tile rebuilds the players: the reused view must follow, or it
                                    // keeps showing a released player (black tile).
                                    update = { view -> if (view.player !== players[i]) view.player = players[i] },
                                )
                                Text(
                                    (if (i == active) "🔊  " else "") + ch.title,
                                    Modifier.align(Alignment.BottomStart).padding(10.dp)
                                        .background(Color.Black.copy(alpha = if (focused) 0.85f else 0.55f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                    fontSize = 13.sp, fontWeight = if (focused) FontWeight.Bold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (vpnBlocked) {
            Text(
                VpnGate.BLOCKED_MESSAGE,
                Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.85f), RoundedCornerShape(12.dp)).padding(24.dp),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
