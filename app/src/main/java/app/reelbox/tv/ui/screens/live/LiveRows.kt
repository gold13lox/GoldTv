package app.reelbox.tv.ui.screens.live

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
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
import app.reelbox.tv.data.Catchup
import app.reelbox.tv.data.Programme
import app.reelbox.tv.ui.GoldTokens
import app.reelbox.tv.ui.TabularNumbers
import app.reelbox.tv.ui.components.Focusable
import coil.compose.AsyncImage
import coil.request.ImageRequest

internal val CHANNEL_ROW_HEIGHT = 40.dp
private val Dim = GoldTokens.TextDim
private val Faint = GoldTokens.TextFaint
private val ProgressTrack = Color(0x26FFE9C2)
private val CatchupGreen = Color(0xFF6AE08A)
private val OfflineRed = Color(0xFFFF8A80)

/** Small "⟲ Catch-up" pill for channels whose archive can be played. */
@Composable
internal fun CatchupBadge(modifier: Modifier = Modifier) {
    Text(
        "⟲ Catch-up", modifier.background(CatchupGreen.copy(alpha = 0.16f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
        color = CatchupGreen, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
    )
}

/** Small "offline" tag for channels that keep failing to play. */
@Composable
internal fun OfflineTag(modifier: Modifier = Modifier) {
    Text(
        "offline", modifier.background(OfflineRed.copy(alpha = 0.16f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
        color = OfflineRed, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
    )
}

/** Channel logo decoded at a small fixed size (Coil size hint) so big provider PNGs don't eat RAM. */
@Composable
internal fun ChannelLogo(url: String?, modifier: Modifier = Modifier) {
    Box(modifier.background(GoldTokens.Raised, RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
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
            drawRect(ProgressTrack)
            drawRect(accent, size = Size(size.width * fr, size.height))
        },
    )
}

/**
 * Focused rows scroll a name that doesn't fit (marquee), after a short pause; other rows end in "…".
 * The marquee only runs while the text is too wide, so short names stay put.
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.marqueeWhen(focused: Boolean): Modifier =
    if (focused) basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 900) else this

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
    offline: Boolean = false,
) {
    val requester = rememberRegisteredRequester(registry, ch.key)
    val catchup = remember(ch) { Catchup.supported(ch) }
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
        shape = GoldTokens.ShapeS,
        focusScale = 1f,
    ) { focused ->
        Row(
            Modifier.fillMaxSize()
                .background(
                    when {
                        focused -> GoldTokens.focusFill(accent)
                        previewing -> GoldTokens.Raised
                        else -> Color.Transparent
                    },
                )
                // TiviMate-style: the channel in the preview gets an accent bar on its left edge,
                // every other row a hairline divider underneath.
                .drawBehind {
                    if (previewing) drawRect(accent, size = Size(3.dp.toPx(), size.height))
                    if (!previewing && !focused) {
                        drawRect(GoldTokens.Line, topLeft = Offset(0f, size.height - 1.dp.toPx()), size = Size(size.width, 1.dp.toPx()))
                    }
                }
                .alpha(if (!offline) 1f else if (focused) 0.8f else 0.45f)
                .padding(start = 4.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                number?.toString() ?: "", Modifier.width(30.dp), textAlign = TextAlign.End,
                color = if (previewing) accent else Faint, fontSize = 12.sp, style = TabularNumbers,
                fontWeight = if (previewing) FontWeight.Bold else FontWeight.Medium, maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            ChannelLogo(ch.poster, Modifier.width(34.dp).height(21.dp))
            Spacer(Modifier.width(8.dp))
            // One compact line per channel: name | what's on now (with progress) | what's next.
            Row(Modifier.weight(0.9f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    ch.title, Modifier.weight(1f).marqueeWhen(focused), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = GoldTokens.TextHi, maxLines = 1, overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                )
                if (offline) OfflineTag(Modifier.padding(start = 4.dp))
                if (catchup) CatchupBadge(Modifier.padding(start = 4.dp))
                if (fav) Text(" ♥", color = accent, fontSize = 11.sp)
            }
            Spacer(Modifier.width(10.dp))
            val (cur, next) = slot
            Column(Modifier.weight(1.1f)) {
                if (cur != null) {
                    Text(
                        cur.title, fontSize = 12.sp, color = GoldTokens.TextHi.copy(alpha = 0.8f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    ProgressLine(cur, clock, Modifier.padding(top = 2.dp).fillMaxWidth().height(2.dp))
                } else {
                    Text("No programme info", fontSize = 11.sp, color = Faint, maxLines = 1)
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                if (next != null) "${timeText(next.start)}  ${next.title}" else "", Modifier.weight(1f),
                fontSize = 11.sp, color = Faint, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * One row of the groups list. Rows that open ([expandable]: a country, or "Sports") carry a ▸ that
 * turns into ▾ while they are open; what they contain sits underneath, indented by [level] with a
 * thin guide line, so it is always clear what belongs to what. The selected group (the one whose
 * channels are listed) has the accent bar and a brighter body.
 */
@Composable
internal fun GroupRow(
    group: String,
    label: String,
    count: Int,
    selected: Boolean,
    registry: FocusRegistry,
    onFocused: (String) -> Unit,
    onClick: (String) -> Unit,
    onLongClick: ((String) -> Unit)? = null,
    /** 0 = top level, 1 = section inside a country, 2 = sport inside Sports. */
    level: Int = 0,
    expandable: Boolean = false,
    expanded: Boolean = false,
) {
    val requester = rememberRegisteredRequester(registry, group)
    Focusable(
        onClick = { onClick(group) },
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp).focusRequester(requester),
        onLongClick = onLongClick?.let { f -> { f(group) } },
        onFocused = { onFocused(group) },
        shape = GoldTokens.ShapeS,
        focusScale = 1f,
    ) { focused ->
        val accent = MaterialTheme.colorScheme.primary
        val indent = GROUP_INDENT * level
        Row(
            Modifier.fillMaxWidth()
                .background(
                    when {
                        focused -> GoldTokens.focusFill(accent)
                        selected -> Color.White.copy(alpha = 0.08f)
                        expanded -> Color.White.copy(alpha = 0.04f)
                        else -> Color.Transparent
                    },
                )
                .drawBehind {
                    // Selected group: accent bar on the left edge.
                    if (selected) drawRect(accent, size = Size(3.dp.toPx(), size.height))
                    // Nested rows: a hairline down the left of the indent, tying them to the row that opened them.
                    if (level > 0) {
                        val x = (8.dp + GROUP_INDENT * (level - 1) + 5.dp).toPx()
                        drawRect(GoldTokens.LineStrong, topLeft = Offset(x, 0f), size = Size(1.dp.toPx(), size.height))
                    }
                }
                .padding(start = 8.dp + indent, end = 6.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Fixed-width arrow slot, so labels line up whether or not a row opens.
            Text(
                if (!expandable) "" else if (expanded) "▾" else "▸",
                Modifier.width(14.dp), fontSize = 12.sp, maxLines = 1,
                color = if (expanded || focused) accent else Dim,
            )
            Text(
                label, Modifier.weight(1f).marqueeWhen(focused), fontSize = 13.sp,
                color = if (focused || selected || expanded) GoldTokens.TextHi else Dim,
                fontWeight = if (selected || focused || expanded) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1, overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                "$count", fontSize = 11.sp, style = TabularNumbers,
                color = if (selected) accent else Faint, maxLines = 1,
            )
        }
    }
}

/** How far each level of the groups list is pushed in. */
private val GROUP_INDENT = 14.dp

/** Plain action row in the groups pane ("☰ Options"): looks like a group, but isn't one. */
@Composable
internal fun GroupActionRow(
    label: String,
    key: String,
    registry: FocusRegistry,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val requester = rememberRegisteredRequester(registry, key)
    Focusable(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().focusRequester(requester),
        onFocused = onFocused,
        shape = GoldTokens.ShapeS,
        focusScale = 1f,
    ) { focused ->
        Text(
            label,
            Modifier.fillMaxWidth()
                .background(if (focused) GoldTokens.focusFill(MaterialTheme.colorScheme.primary) else Color.White.copy(alpha = 0.05f))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            fontSize = 12.sp,
            color = if (focused) GoldTokens.TextHi else Dim,
            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Last row of the channel list: "Show hidden channels (N)" / "Hide offline channels (N)".
 * Registered under [HIDDEN_TOGGLE_KEY] so focus can enter the list on it when every channel is hidden.
 */
@Composable
internal fun HiddenToggleRow(
    count: Int, showing: Boolean, registry: FocusRegistry, onClick: () -> Unit, onFocused: () -> Unit = {},
) {
    val requester = rememberRegisteredRequester(registry, HIDDEN_TOGGLE_KEY)
    Focusable(
        onClick = onClick,
        onFocused = onFocused,
        modifier = Modifier.fillMaxWidth().height(44.dp).focusRequester(requester),
        shape = GoldTokens.ShapeS,
        focusScale = 1f,
    ) { focused ->
        Row(
            Modifier.fillMaxSize()
                .background(if (focused) GoldTokens.focusFill(MaterialTheme.colorScheme.primary) else Color.Transparent)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (showing) "✓  Showing offline channels ($count) · hide them" else "Show hidden channels ($count)",
                Modifier.weight(1f), fontSize = 13.sp, color = if (focused) GoldTokens.TextHi else Dim, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            OfflineTag()
        }
    }
}

/** Big typed-number bubble with the channel it will land on. */
@Composable
internal fun NumberOverlay(typed: String, match: CatalogItem?, modifier: Modifier = Modifier) {
    if (typed.isEmpty()) return
    Column(
        modifier.background(GoldTokens.Glass, GoldTokens.ShapeL)
            .border(1.dp, GoldTokens.LineStrong, GoldTokens.ShapeL)
            .padding(horizontal = 28.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            typed, fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp,
            color = MaterialTheme.colorScheme.primary, style = TabularNumbers,
        )
        Text(
            match?.title ?: "No channel", fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (match == null) Faint else GoldTokens.TextHi, modifier = Modifier.width(220.dp), textAlign = TextAlign.Center,
        )
    }
}
