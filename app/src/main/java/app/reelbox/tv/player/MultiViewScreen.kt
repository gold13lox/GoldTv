package app.reelbox.tv.player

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
import androidx.compose.runtime.remember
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
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.reelbox.tv.Graph
import app.reelbox.tv.MainActivity
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.components.Centered
import app.reelbox.tv.ui.components.Focusable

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

    val players = remember(channels) { channels.map { PlayerFactory.build(ctx, state.settings) } }
    var active by remember { mutableIntStateOf(0) }
    val firstFocus = remember { FocusRequester() }

    DisposableEffect(players) {
        players.forEachIndexed { i, p ->
            val ch = channels[i]
            p.setMediaItem(PlayerFactory.mediaItem(vm.ordered(ch.variants).first().url))
            p.volume = if (i == 0) 1f else 0f
            p.prepare()
            p.playWhenReady = true
        }
        (ctx as? MainActivity)?.keepScreenOn(true)
        onDispose {
            players.forEach { it.release() }
            (ctx as? MainActivity)?.keepScreenOn(false)
        }
    }
    LaunchedEffect(active, players) { players.forEachIndexed { i, p -> p.volume = if (i == active) 1f else 0f } }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    val rows = channels.indices.chunked(2)
    Column(Modifier.fillMaxSize().background(Color.Black).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
}
