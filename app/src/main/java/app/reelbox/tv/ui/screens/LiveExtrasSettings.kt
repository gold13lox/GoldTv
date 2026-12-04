package app.reelbox.tv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.Graph
import app.reelbox.tv.data.AppSettings
import app.reelbox.tv.ui.components.Chip
import app.reelbox.tv.ui.components.TvButton

/** Settings → Live TV: offline (dead) channel handling. */
@Composable
fun LiveExtrasSettings() {
    val state by Graph.store.state.collectAsState()
    val dead by Graph.health.dead.collectAsState()
    val s = state.settings
    fun set(f: (AppSettings) -> AppSettings) = Graph.store.updateSettings(f)
    LaunchedEffect(Unit) { Graph.health.refresh() }

    Column(Modifier.fillMaxWidth()) {
        Text(
            "Live TV", Modifier.padding(top = 30.dp, bottom = 10.dp),
            style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
        )

        LiveLabel("Hide channels that don't work")
        LiveChoices(listOf(true to "Hide", false to "Show, dimmed"), s.hideDeadChannels) { v -> set { it.copy(hideDeadChannels = v) } }
        Text(
            "A channel that fails to start (after trying all its sources) is marked offline. GoldTv only learns this from what you " +
                "watch (it never scans in the background, so it can't use up your provider's connections) and tries " +
                "offline channels again after 24 hours. Favourites are never hidden. Hold OK on a group in Live TV " +
                "to check its channels now.",
            Modifier.padding(top = 8.dp).widthIn(max = 760.dp), color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp,
        )

        LiveLabel(if (dead.isEmpty()) "No channels are marked offline" else "${dead.size} channel${if (dead.size == 1) " is" else "s are"} marked offline")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvButton("Reset offline marks", {
                Graph.health.resetAll()
            })
        }
    }
}

@Composable
private fun LiveLabel(text: String) {
    Text(text, Modifier.padding(top = 12.dp, bottom = 6.dp), color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp)
}

@Composable
private fun <T> LiveChoices(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) -> Chip(label, v == selected, { onPick(v) }) }
    }
}
