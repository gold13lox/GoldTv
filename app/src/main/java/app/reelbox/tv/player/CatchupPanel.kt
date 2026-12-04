package app.reelbox.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.Graph
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.Catchup
import app.reelbox.tv.data.Programme
import app.reelbox.tv.ui.components.Focusable
import app.reelbox.tv.ui.components.VSpace
import java.text.DateFormat
import java.util.Date

private val CatchupGreen = Color(0xFF6AE08A)

/**
 * Catch-up quick menu over the live player (Rewind, or hold Left): start the current show from the
 * beginning, or jump into one of today's earlier programmes from the provider's archive.
 * [focus] goes on the first entry; the player screen requests it once the panel is shown.
 */
@Composable
internal fun CatchupPanel(
    ch: CatalogItem,
    focus: FocusRequester,
    onPlay: (Programme) -> Unit,
    onClose: () -> Unit,
) {
    val now = remember(ch.key) { System.currentTimeMillis() }
    val cur = remember(ch.key) { Graph.epg.nowAndNext(ch.key, now).first?.takeIf { Catchup.playable(ch, it, now) } }
    val earlier = remember(ch.key) { Catchup.earlierToday(ch, now) }
    val time = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    fun hm(t: Long) = time.format(Date(t))
    var first = true
    fun firstMod(): Modifier = if (first) { first = false; Modifier.focusRequester(focus) } else Modifier

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))) {
        Column(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(440.dp)
                .background(Color(0xF015151B)).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("⟲ Catch-up", color = CatchupGreen, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(ch.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            VSpace(6.dp)

            if (cur != null) {
                val ago = ((now - cur.start) / 60_000L).coerceAtLeast(0L)
                CatchupOption(
                    "⟲  Start this show from the beginning",
                    "${cur.title}  ·  started ${hm(cur.start)} ($ago min ago)",
                    firstMod(),
                ) { onPlay(cur) }
            }

            Text(
                "Earlier today", Modifier.padding(top = 14.dp, bottom = 2.dp),
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp,
            )
            if (earlier.isEmpty()) {
                Text(
                    if (cur == null) "No guide information for this channel, so there's nothing to pick."
                    else "No earlier programmes in the guide.",
                    color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp,
                )
            }
            earlier.forEach { p ->
                CatchupOption("${hm(p.start)}  ${p.title}", "${hm(p.start)} – ${hm(p.stop)}", firstMod()) { onPlay(p) }
            }

            VSpace(8.dp)
            CatchupOption("Back to live", null, firstMod()) { onClose() }
        }
    }
}

@Composable
private fun CatchupOption(label: String, detail: String?, modifier: Modifier, onClick: () -> Unit) {
    Focusable(onClick, modifier.fillMaxWidth(), focusScale = 1.02f, shape = RoundedCornerShape(8.dp)) { f ->
        Column(
            Modifier.fillMaxWidth().background(if (f) Color.White else Color.Transparent).padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Row {
                Text(label, color = if (f) Color.Black else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            }
            if (detail != null) {
                Text(detail, color = if (f) Color.Black.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.5f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
