package app.reelbox.tv.ui.screens.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.Graph
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.Programme
import app.reelbox.tv.ui.components.Focusable
import coil.compose.AsyncImage
import coil.request.ImageRequest

internal val CHANNEL_ROW_HEIGHT = 64.dp
private val Dim = Color.White.copy(alpha = 0.5f)
private val Faint = Color.White.copy(alpha = 0.35f)
private val CatchupGreen = Color(0xFF6AE08A)

/** Channel logo decoded at a small fixed size (Coil size hint) so big provider PNGs don't eat RAM. */
@Composable
internal fun ChannelLogo(url: String?, modifier: Modifier = Modifier) {
    Box(modifier.background(Color(0xFF22222A), RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
        if (url != null) {
            val ctx = LocalContext.current
            val request = remember(url) {
                ImageRequest.Builder(ctx).data(url).size(LOGO_PX_W, LOGO_PX_H).crossfade(false).build()
            }
            AsyncImage(
                model = request, contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(3.dp),
            )
        }
    }
}

/** Thin programme progress bar. The clock is read in the draw phase only: ticks redraw, never recompose. */
@Composable
internal fun ProgressLine(p: Programme, clock: State<Long>, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier.drawBehind {
            val span = (p.stop - p.start).coerceAtLeast(1L)
            val fr = ((clock.value - p.start).toFloat() / span).coerceIn(0f, 1f)
            drawRect(Color.White.copy(alpha = 0.15f))
            drawRect(accent, size = Size(size.width * fr, size.height))
        },
    )
}

/**
 * One TiviMate-style row: number · logo · name, then a mini guide (now + progress, next).
 * Recomposes only when its own inputs change or its now/next programme flips over.
 */
@Composable
internal fun ChannelRow(
    ch: CatalogItem,
    number: Int?,
    guide: Map<String, List<Programme>>,
    clock: State<Long>,
    fav: Boolean,
    previewing: Boolean,
    registry: FocusRegistry,
    onFocused: (CatalogItem) -> Unit,
    onClick: (CatalogItem) -> Unit,
    onLongClick: (CatalogItem) -> Unit,
) {
    val requester = rememberRegisteredRequester(registry, ch.key)
    // Binary search in the EPG; re-evaluated each minute tick but only recomposes when now/next flips.
    // `guide` is the key: a new guide map means new programmes.
    val slot by remember(ch.key, guide, clock) {
        derivedStateOf(structuralEqualityPolicy()) { Graph.epg.nowAndNext(ch.key, clock.value) }
    }
    val accent = MaterialTheme.colorScheme.primary
    Focusable(
        onClick = { onClick(ch) },
        modifier = Modifier.fillMaxWidth().height(CHANNEL_ROW_HEIGHT).focusRequester(requester),
        onLongClick = { onLongClick(ch) },
        onFocused = { onFocused(ch) },
        shape = RoundedCornerShape(6.dp),
        focusScale = 1f,
    ) { focused ->
        Row(
            Modifier.fillMaxSize()
                .background(
                    when {
                        focused -> Color.White.copy(alpha = 0.16f)
                        previewing -> accent.copy(alpha = 0.14f)
                        else -> Color.White.copy(alpha = 0.04f)
                    },
                )
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                number?.toString() ?: "", Modifier.width(34.dp), textAlign = TextAlign.End,
                color = if (previewing) accent else Dim, fontSize = 12.sp,
                fontWeight = if (previewing) FontWeight.Bold else FontWeight.Normal, maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            ChannelLogo(ch.poster, Modifier.width(44.dp).height(26.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        ch.title, Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (ch.archiveDays > 0) Text(" ⟲", color = CatchupGreen, fontSize = 11.sp)
                    if (fav) Text(" ♥", color = accent, fontSize = 11.sp)
                }
                val (cur, next) = slot
                if (cur != null) {
                    Text(
                        "${timeText(cur.start)}  ${cur.title}", fontSize = 12.sp, color = Color.White.copy(alpha = 0.8f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    ProgressLine(cur, clock, Modifier.padding(vertical = 2.dp).fillMaxWidth().height(2.dp))
                } else {
                    Text("No programme info", fontSize = 11.sp, color = Faint, maxLines = 1)
                }
                if (next != null) {
                    Text(
                        "${timeText(next.start)}  ${next.title}", fontSize = 11.sp, color = Faint,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun GroupRow(
    group: String,
    count: Int,
    selected: Boolean,
    registry: FocusRegistry,
    onFocused: (String) -> Unit,
    onClick: (String) -> Unit,
) {
    val requester = rememberRegisteredRequester(registry, group)
    Focusable(
        onClick = { onClick(group) },
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp).focusRequester(requester),
        onFocused = { onFocused(group) },
        shape = RoundedCornerShape(6.dp),
        focusScale = 1f,
    ) { focused ->
        Row(
            Modifier.fillMaxWidth()
                .background(
                    when {
                        focused -> Color.White
                        selected -> Color.White.copy(alpha = 0.12f)
                        else -> Color.Transparent
                    },
                )
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                groupLabel(group), Modifier.weight(1f), fontSize = 13.sp,
                color = if (focused) Color.Black else Color.White,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text("$count", fontSize = 11.sp, color = if (focused) Color.Black.copy(alpha = 0.6f) else Dim, maxLines = 1)
        }
    }
}

/** Big typed-number bubble with the channel it will land on. */
@Composable
internal fun NumberOverlay(typed: String, match: CatalogItem?, modifier: Modifier = Modifier) {
    if (typed.isEmpty()) return
    Column(
        modifier.background(Color(0xEE121218), RoundedCornerShape(12.dp)).padding(horizontal = 24.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(typed, fontSize = 40.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
        Text(
            match?.title ?: "No channel", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (match == null) Faint else Color.White, modifier = Modifier.width(200.dp), textAlign = TextAlign.Center,
        )
    }
}
