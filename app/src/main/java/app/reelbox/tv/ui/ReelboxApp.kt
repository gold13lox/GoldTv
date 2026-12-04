package app.reelbox.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.reelbox.tv.Graph
import app.reelbox.tv.player.LiveRetractOverlay
import app.reelbox.tv.player.MultiViewScreen
import app.reelbox.tv.player.PlayerScreen
import app.reelbox.tv.ui.screens.MainScreen
import app.reelbox.tv.ui.screens.MovieScreen
import app.reelbox.tv.ui.screens.PersonScreen
import app.reelbox.tv.ui.screens.ProfilesScreen
import app.reelbox.tv.ui.screens.SeriesScreen
import app.reelbox.tv.ui.screens.SetupScreen
import kotlinx.coroutines.delay

@Composable
fun ReelboxApp(vm: AppViewModel = viewModel()) {
    val state by Graph.store.state.collectAsState()
    ReelboxTheme(state.settings) {
        // Warm near-black with a soft gold light from the top-left corner (one static gradient, drawn once).
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).background(GoldTokens.glow)) {
            // Back never closes the app (it's too easy to press by accident on a TV remote): it goes back a
            // screen, then to Home; closing is Settings → Exit GoldTv.
            BackHandler(enabled = true) {
                when {
                    vm.stack.size > 1 -> vm.pop()
                    vm.current == Screen.Main && vm.tab != Tab.HOME -> vm.tab = Tab.HOME
                    else -> vm.say("To close GoldTv, use Settings → Exit GoldTv")
                }
            }
            // key(): a new screen of the same type (movie → similar movie, player → catch-up player)
            // must get fresh state instead of reusing the previous one.
            val s = vm.current
            key(s, vm.stack.size) { when (s) {
                Screen.Setup -> SetupScreen(vm)
                Screen.Profiles -> ProfilesScreen(vm)
                Screen.Main -> MainScreen(vm)
                is Screen.Movie -> MovieScreen(vm, s.key)
                is Screen.Series -> SeriesScreen(vm, s.key)
                is Screen.Person -> PersonScreen(vm, s.id, s.name)
                is Screen.Player -> PlayerScreen(vm, s.req)
                Screen.MultiView -> MultiViewScreen(vm)
            } }
            // Back from full-screen live TV: the picture shrinks into the Live TV preview (only while that runs).
            LiveRetractOverlay(vm)
            vm.toast?.let { msg ->
                LaunchedEffect(msg) { delay(3500); vm.toast = null }
                Text(
                    msg,
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp)
                        .background(GoldTokens.Glass, RoundedCornerShape(12.dp))
                        .border(1.dp, GoldTokens.LineStrong, RoundedCornerShape(12.dp))
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                    color = GoldTokens.TextHi,
                )
            }
        }
    }
}
