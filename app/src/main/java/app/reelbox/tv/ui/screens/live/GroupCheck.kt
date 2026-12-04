package app.reelbox.tv.ui.screens.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.reelbox.tv.Graph
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.player.PlayerFactory
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.GoldTokens
import app.reelbox.tv.ui.components.TvButton

/**
 * "Check this group" (hold OK or Menu on a group). Only ever started by the user: it tries the
 * group's channels one at a time with a short timeout and marks the ones that don't answer as
 * offline. [onBeforeStart] stops the preview first so the check is the only connection; the check
 * itself stops the moment any playback starts.
 */
@Composable
internal fun GroupCheckDialog(
    vm: AppViewModel,
    group: String,
    channels: List<CatalogItem>,
    onBeforeStart: () -> Unit,
    onDismiss: () -> Unit,
) {
    val progress by Graph.health.check.collectAsState()
    val first = remember { FocusRequester() }
    // The dialog opens while OK is still held on the group: ignore that hold's repeats and its release
    // (they would press "Check") until a fresh key press arrives.
    val armed = remember { booleanArrayOf(false) }
    // Leaving the dialog (Back, Close, tab change) always ends the check.
    DisposableEffect(Unit) {
        Graph.health.dismissCheck()
        onDispose { Graph.health.dismissCheck() }
    }
    val p = progress
    val phase = when {
        p == null -> 0
        !p.finished -> 1
        else -> 2
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(480.dp).background(GoldTokens.Elevated, GoldTokens.ShapeL).padding(22.dp)
                .onPreviewKeyEvent { e ->
                    if (armed[0]) false
                    else if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) { armed[0] = true; false }
                    else true
                },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Check \"${groupLabel(group)}\"", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            when (phase) {
                0 -> {
                    val minutes = ((channels.size * 3 + 59) / 60).coerceAtLeast(1)
                    Text(
                        "Tries each of the ${channels.size} channels one at a time (a few seconds each, about $minutes min " +
                            "in all) and marks the ones that don't answer as offline. Uses a single connection and stops " +
                            "as soon as you play something.",
                        color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (channels.isNotEmpty()) {
                            TvButton("Check ${channels.size} channels", {
                                onBeforeStart()
                                val format = Graph.store.state.value.settings.liveFormat
                                Graph.health.startCheck(groupLabel(group), channels) { ch ->
                                    vm.ordered(ch.variants).map { PlayerFactory.liveUrlFor(it.url, format) }
                                }
                            }, Modifier.focusRequester(first), primary = true)
                            TvButton("Cancel", onDismiss)
                        } else {
                            TvButton("Close", onDismiss, Modifier.focusRequester(first))
                        }
                    }
                }
                1 -> {
                    val cur = p!!
                    Text("Checking ${(cur.done + 1).coerceAtMost(cur.total)} of ${cur.total}", fontWeight = FontWeight.SemiBold)
                    Text(cur.current ?: "Starting…", color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    CheckBar(if (cur.total > 0) cur.done.toFloat() / cur.total else 0f)
                    Text("${cur.offline} offline so far", color = Color(0xFFFF8A80), fontSize = 13.sp)
                    TvButton("Stop", { Graph.health.stopCheck() }, Modifier.focusRequester(first), primary = true)
                }
                else -> {
                    val cur = p!!
                    val checked = cur.done
                    Text(
                        if (checked >= cur.total) "Done: ${cur.offline} of ${cur.total} channels didn't answer."
                        else "Checked $checked of ${cur.total}: ${cur.offline} didn't answer.",
                        fontWeight = FontWeight.SemiBold,
                    )
                    cur.note?.let { Text(it, color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp) }
                    Text(
                        "Offline channels are hidden or dimmed and tried again automatically after 24 hours.",
                        color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp,
                    )
                    TvButton("Close", onDismiss, Modifier.focusRequester(first), primary = true)
                }
            }
        }
        // The focused button changes with each phase: put focus on the new one.
        LaunchedEffect(phase) {
            withFrameNanos { }
            runCatching { first.requestFocus() }
        }
    }
}

@Composable
private fun CheckBar(fraction: Float) {
    val accent = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.15f))) {
        if (fraction > 0f) Row(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).background(accent)) {}
    }
}
