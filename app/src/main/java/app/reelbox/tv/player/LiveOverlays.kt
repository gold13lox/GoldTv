package app.reelbox.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.Graph
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.Programme
import app.reelbox.tv.ui.GoldTokens
import app.reelbox.tv.ui.TabularNumbers
import app.reelbox.tv.ui.components.Focusable
import app.reelbox.tv.ui.screens.live.ChannelLogo
import java.text.DateFormat
import java.util.Date

private fun clock(t: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(t))

/** One list the channel panel can show ("Canada › Sports", "Favorites", "Recent"). */
internal class ChannelTab(val title: String, val channels: List<CatalogItem>)

/**
 * Channel list over the full-screen picture (OK or Left while watching live TV), TiviMate-style: the
 * channels of the group you came from with what's on now, the current channel under the focus. OK
 * switches to a channel without leaving the video; Left / Right flip between the lists in [tabs]
 * (this group, Favorites, Recent); Back closes. The video keeps playing behind it.
 *
 * [focus] is put on the current channel (or the first row) of the list being shown.
 */
@Composable
internal fun ChannelListPanel(
    tabs: List<ChannelTab>,
    currentKey: String,
    focus: FocusRequester,
    onPick: (CatalogItem, List<CatalogItem>) -> Unit,
    onClose: () -> Unit,
) {
    if (tabs.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    var tabIndex by remember { mutableIntStateOf(0) }
    val tab = tabs[tabIndex.coerceIn(0, tabs.lastIndex)]
    val list = tab.channels
    // Row that gets the focus when a list is shown: the channel being watched, else the top one.
    val target = remember(tab) { list.indexOfFirst { it.key == currentKey }.coerceAtLeast(0) }
    var focusedCh by remember(tab) { mutableStateOf(list.getOrNull(target)) }
    val hasFocus = remember { booleanArrayOf(false) }

    Box(Modifier.fillMaxSize().background(ListScrim)) {
        Column(
            Modifier.align(Alignment.CenterStart).fillMaxHeight().width(400.dp)
                .background(GoldTokens.Glass)
                .drawBehind { drawRect(GoldTokens.LineStrong, topLeft = androidx.compose.ui.geometry.Offset(size.width - 1.dp.toPx(), 0f), size = Size(1.dp.toPx(), size.height)) }
                .onPreviewKeyEvent { e ->
                    // Left / Right: the next list. Swallowed even with a single list, so focus can't wander off.
                    if (e.key != Key.DirectionLeft && e.key != Key.DirectionRight) return@onPreviewKeyEvent false
                    if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0 && tabs.size > 1) {
                        val step = if (e.key == Key.DirectionRight) 1 else -1
                        tabIndex = (tabIndex + step + tabs.size) % tabs.size
                    }
                    true
                }
                .padding(top = 22.dp, bottom = 14.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                if (tabs.size > 1) Text("◀  ", color = GoldTokens.TextFaint, fontSize = 13.sp)
                Text(
                    tab.title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium,
                    color = GoldTokens.TextHi, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (tabs.size > 1) Text("  ▶", color = GoldTokens.TextFaint, fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                Text("${list.size}", color = GoldTokens.TextFaint, fontSize = 13.sp, style = TabularNumbers)
            }
            Text(
                if (tabs.size > 1) "OK = watch  ·  ◀ ▶ = ${tabs.joinToString(" / ") { it.title }}  ·  Back = close"
                else "OK = watch  ·  Back = close",
                Modifier.padding(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 8.dp),
                color = GoldTokens.TextFaint, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (list.isEmpty()) {
                // Keeps the focus inside the panel, so Left / Right still reach the other lists.
                Focusable({}, Modifier.padding(horizontal = 14.dp).fillMaxWidth().focusRequester(focus), focusScale = 1f, shape = GoldTokens.ShapeS) {
                    Text(
                        "Nothing here yet. Press ◀ or ▶ for another list.", Modifier.padding(12.dp),
                        color = GoldTokens.TextDim, fontSize = 13.sp,
                    )
                }
                Spacer(Modifier.weight(1f))
            } else {
                // A new list state per list, opening near the channel being watched.
                val listState = key(tab) { rememberLazyListState(initialFirstVisibleItemIndex = (target - 3).coerceAtLeast(0)) }
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth().onFocusChanged { hasFocus[0] = it.hasFocus },
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    itemsIndexed(list, key = { _, ch -> ch.key }, contentType = { _, _ -> 0 }) { i, ch ->
                        PanelChannelRow(
                            ch, number = ch.number ?: (i + 1), current = ch.key == currentKey,
                            modifier = if (i == target) Modifier.focusRequester(focus) else Modifier,
                            onFocused = { focusedCh = ch },
                            onClick = { onPick(ch, list) },
                        )
                    }
                }
            }
            NowNextFooter(focusedCh)
        }
    }

    // Focus goes to the target row of whichever list is showing (a row needs a frame or two to exist).
    LaunchedEffect(tab) {
        hasFocus[0] = false
        repeat(15) {
            withFrameNanos { }
            if (hasFocus[0]) return@LaunchedEffect
            runCatching { focus.requestFocus() }
        }
    }
}

/** Darkens the picture under the list, fading out to the right so the video stays watchable. */
private val ListScrim = androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0x8C000000), Color(0x26000000), Color.Transparent))

@Composable
private fun PanelChannelRow(
    ch: CatalogItem,
    number: Int,
    current: Boolean,
    modifier: Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val nowTitle = remember(ch.key) { Graph.epg.nowAndNext(ch.key).first?.title }
    val accent = MaterialTheme.colorScheme.primary
    Focusable(onClick, modifier.fillMaxWidth().height(50.dp), onFocused = onFocused, shape = GoldTokens.ShapeS, focusScale = 1f) { focused ->
        Row(
            Modifier.fillMaxSize()
                .background(
                    when {
                        focused -> GoldTokens.focusFill(accent)
                        current -> Color.White.copy(alpha = 0.07f)
                        else -> Color.Transparent
                    },
                )
                // The channel being watched: accent bar on the left edge.
                .drawBehind { if (current) drawRect(accent, size = Size(3.dp.toPx(), size.height)) }
                .padding(start = 6.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "$number", Modifier.width(34.dp), textAlign = TextAlign.End, fontSize = 12.sp, style = TabularNumbers,
                color = if (current) accent else GoldTokens.TextFaint, fontWeight = if (current) FontWeight.Bold else FontWeight.Medium, maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            ChannelLogo(ch.poster, Modifier.width(40.dp).height(24.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    ch.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = GoldTokens.TextHi,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    nowTitle ?: "No programme info", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (nowTitle != null) GoldTokens.TextDim else GoldTokens.TextFaint,
                )
            }
            if (current) Text("▶", color = accent, fontSize = 11.sp, modifier = Modifier.padding(start = 6.dp))
        }
    }
}

/** Now and next of the channel under the focus, at the foot of the channel panel. */
@Composable
private fun NowNextFooter(ch: CatalogItem?) {
    val slot = remember(ch?.key) {
        if (ch == null) Pair<Programme?, Programme?>(null, null) else Graph.epg.nowAndNext(ch.key)
    }
    val (now, next) = slot
    Column(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 8.dp).height(52.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (now != null) {
            Text(
                "Now  ${clock(now.start)} – ${clock(now.stop)}  ${now.title}", color = GoldTokens.TextHi, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (next != null) {
            Text(
                "Next  ${clock(next.start)}  ${next.title}", color = GoldTokens.TextDim, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Channel banner shown for a few seconds after every channel change (and when a channel opens): number,
 * name, what's on now with its times and progress, what's next, and the keys that matter while watching.
 */
@Composable
internal fun LiveInfoBanner(ch: CatalogItem?, title: String, modifier: Modifier = Modifier) {
    val key = ch?.key
    val at = remember(key) { System.currentTimeMillis() }
    val slot = remember(key) {
        if (key == null) Pair<Programme?, Programme?>(null, null) else Graph.epg.nowAndNext(key, at)
    }
    val (now, next) = slot
    val accent = MaterialTheme.colorScheme.primary
    Column(
        modifier.background(GoldTokens.Glass, GoldTokens.ShapeL).border(1.dp, GoldTokens.Line, GoldTokens.ShapeL)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (ch?.poster != null) {
                ChannelLogo(ch.poster, Modifier.width(60.dp).height(34.dp))
                Spacer(Modifier.width(12.dp))
            }
            ch?.number?.let {
                Text("$it", color = accent, fontSize = 20.sp, fontWeight = FontWeight.Bold, style = TabularNumbers)
                Spacer(Modifier.width(10.dp))
            }
            Text(
                title, Modifier.weight(1f), color = GoldTokens.TextHi, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(clock(at), color = GoldTokens.TextDim, fontSize = 14.sp, style = TabularNumbers)
        }
        if (now != null) {
            Text(
                "Now   ${clock(now.start)} – ${clock(now.stop)}   ${now.title}", color = GoldTokens.TextHi, fontSize = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val fraction = ((at - now.start).toFloat() / (now.stop - now.start).coerceAtLeast(1L)).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(3.dp).background(Color(0x26FFE9C2))) {
                Box(Modifier.fillMaxWidth(fraction).height(3.dp).background(accent))
            }
        } else {
            Text("No programme information for this channel", color = GoldTokens.TextFaint, fontSize = 13.sp)
        }
        if (next != null) {
            Text(
                "Next  ${clock(next.start)}   ${next.title}", color = GoldTokens.TextDim, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            "OK = channel list  ·  ▲▼ = change channel  ·  ⏩ = last channel  ·  ☰ = options",
            Modifier.padding(top = 2.dp), color = GoldTokens.TextFaint, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
