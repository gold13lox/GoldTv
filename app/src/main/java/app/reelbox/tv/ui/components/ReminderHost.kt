package app.reelbox.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.reelbox.tv.Graph
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.Reminder
import app.reelbox.tv.data.Reminders
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.GoldTokens
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/**
 * Shows "Starting now: …" for reminders set in the TV guide, a minute before the programme starts.
 * Put it on every screen where a reminder should be able to appear (main screens, the player).
 * [onWatch] switches to the channel; by default the channel is opened the same way the phone remote
 * does it (leaving any player first).
 */
@Composable
fun ReminderHost(vm: AppViewModel, onWatch: ((CatalogItem) -> Unit)? = null) {
    val state by Graph.store.state.collectAsState()
    val reminders = state.settings.reminders
    var due by remember { mutableStateOf<Reminder?>(null) }

    LaunchedEffect(reminders) {
        if (reminders.isEmpty()) { due = null; return@LaunchedEffect }
        while (true) {
            val now = System.currentTimeMillis()
            if (reminders.any { Reminders.isStale(it, now) }) {
                Reminders.prune(now) // changes the list: this effect starts again with the new one
                return@LaunchedEffect
            }
            val next = reminders.minByOrNull { it.start } ?: return@LaunchedEffect
            val wait = next.start - Reminders.LEAD_MS - now
            if (wait <= 0) {
                due = next // stays up until answered (answering removes it, which restarts this effect)
                return@LaunchedEffect
            }
            delay(wait.coerceIn(1_000L, 30_000L))
        }
    }

    val r = due ?: return
    val first = remember(r) { FocusRequester() }
    val time = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    fun close() {
        due = null
        Reminders.remove(r)
    }
    Dialog(onDismissRequest = { close() }) {
        Column(
            Modifier.width(440.dp).background(GoldTokens.Elevated, GoldTokens.ShapeL).border(1.dp, GoldTokens.LineStrong, GoldTokens.ShapeL).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Reminder", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Text(r.title, style = MaterialTheme.typography.titleLarge, color = GoldTokens.TextHi, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                "${r.channelTitle}  ·  starts ${time.format(Date(r.start))}",
                color = GoldTokens.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvButton("▶  Watch", {
                    val ch = Graph.catalog.catalog.value.byKey[r.channelKey]
                    close()
                    when {
                        ch == null -> vm.say("That channel is no longer in the playlist")
                        onWatch != null -> onWatch(ch)
                        else -> vm.openFromRemote(ch.key)
                    }
                }, Modifier.focusRequester(first), primary = true)
                TvButton("Not now", { close() })
            }
        }
        LaunchedEffect(r) {
            withFrameNanos { }
            runCatching { first.requestFocus() }
        }
    }
}
