package app.reelbox.tv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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

/** Settings → Smooth playback: buffer size, video decoder, frame-rate matching, stats overlay. */
@Composable
fun SmoothPlaybackSettings() {
    val state by Graph.store.state.collectAsState()
    val s = state.settings
    fun set(f: (AppSettings) -> AppSettings) = Graph.store.updateSettings(f)

    Column(Modifier.fillMaxWidth()) {
        Text(
            "Smooth playback", Modifier.padding(top = 30.dp, bottom = 10.dp),
            style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
        )
        SmoothHint("Applies the next time you open a channel or video.")

        SmoothLabel("Buffer")
        SmoothChoices(
            listOf("low" to "Fast zapping", "balanced" to "Balanced", "max" to "Max (VPN / weak Wi-Fi)"),
            s.bufferPreset,
        ) { v -> set { it.copy(bufferPreset = v) } }
        SmoothHint(
            when (s.bufferPreset) {
                "low" -> "Channels start fastest; less protection against hiccups."
                "max" -> "Sits further behind live and keeps more buffered: fewest stalls on NordVPN or a slow connection."
                else -> "Good for most connections."
            },
        )

        SmoothLabel("Video decoder")
        SmoothChoices(
            listOf("auto" to "Auto", "hardware" to "Hardware only", "software" to "Software first"),
            s.decoderMode,
        ) { v -> set { it.copy(decoderMode = v) } }
        SmoothHint(
            when (s.decoderMode) {
                "hardware" -> "Never falls back to slow software decoding; a stream the chip can't play moves to the next source."
                "software" -> "Can fix green/broken pictures on some channels, but uses much more CPU (may lag on a Fire TV Stick)."
                else -> "Hardware first, software only if needed. Recommended."
            },
        )

        SmoothLabel("Match the TV's refresh rate to the video")
        SmoothChoices(listOf(false to "Off", true to "On"), s.frameRateMatching) { v -> set { it.copy(frameRateMatching = v) } }
        SmoothHint("Smoother motion (e.g. 50 Hz for 25 fps sports). The screen may go black for a second when it switches.")

        SmoothLabel("Stream stats overlay")
        SmoothChoices(listOf(false to "Off", true to "On"), s.showStreamStats) { v -> set { it.copy(showStreamStats = v) } }
        SmoothHint("Resolution, fps, bitrate, buffer, dropped frames, VPN and reconnects. Also in the player's options (☰).")
    }
}

@Composable
private fun SmoothLabel(text: String) {
    Text(text, Modifier.padding(top = 12.dp, bottom = 6.dp), color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp)
}

@Composable
private fun SmoothHint(text: String) {
    Text(text, Modifier.padding(top = 4.dp), color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> SmoothChoices(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) -> Chip(label, v == selected, { onPick(v) }) }
    }
}
