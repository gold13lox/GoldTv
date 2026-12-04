package app.reelbox.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.reelbox.tv.Graph
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.Catchup
import app.reelbox.tv.data.GenreClassifier
import app.reelbox.tv.data.Programme
import app.reelbox.tv.data.RecStatus
import app.reelbox.tv.data.Recorder
import app.reelbox.tv.player.LiveHandoff
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.GoldTokens
import app.reelbox.tv.ui.Screen
import app.reelbox.tv.ui.TabularNumbers
import app.reelbox.tv.ui.components.Centered
import app.reelbox.tv.ui.components.Chip
import app.reelbox.tv.ui.components.Focusable
import app.reelbox.tv.ui.components.TvButton
import app.reelbox.tv.ui.components.VSpace
import app.reelbox.tv.ui.screens.live.CatchupBadge
import app.reelbox.tv.ui.screens.live.ChannelRow
import app.reelbox.tv.ui.screens.live.FocusRegistry
import app.reelbox.tv.ui.screens.live.GROUP_ALL
import app.reelbox.tv.ui.screens.live.GROUP_DWELL_MS
import app.reelbox.tv.ui.screens.live.GROUP_FAVORITES
import app.reelbox.tv.ui.screens.live.GroupCheckDialog
import app.reelbox.tv.ui.screens.live.GroupRow
import app.reelbox.tv.ui.screens.live.HIDDEN_TOGGLE_KEY
import app.reelbox.tv.ui.screens.live.HiddenToggleRow
import app.reelbox.tv.ui.screens.live.LiveController
import app.reelbox.tv.ui.screens.live.LiveMemory
import app.reelbox.tv.ui.screens.live.LivePrep
import app.reelbox.tv.ui.screens.live.LivePreviewPane
import app.reelbox.tv.ui.screens.live.NUMBER_TIMEOUT_MS
import app.reelbox.tv.ui.screens.live.NumberOverlay
import app.reelbox.tv.ui.screens.live.Pane
import app.reelbox.tv.ui.screens.live.applyHidden
import app.reelbox.tv.ui.screens.live.channelNumbers
import app.reelbox.tv.ui.screens.live.filterGroup
import app.reelbox.tv.ui.screens.live.hasSportsLevel
import app.reelbox.tv.ui.screens.live.isCountryGroup
import app.reelbox.tv.ui.screens.live.countryOf
import app.reelbox.tv.ui.screens.live.groupCounts
import app.reelbox.tv.ui.screens.live.groupLabel
import app.reelbox.tv.ui.screens.live.initialIndexFor
import app.reelbox.tv.ui.screens.live.liveGroups
import app.reelbox.tv.ui.screens.live.numbersToChannels
import app.reelbox.tv.ui.screens.live.rememberMinuteClock
import app.reelbox.tv.ui.screens.live.rememberRegisteredRequester
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private val timeFmt: DateFormat get() = DateFormat.getTimeInstance(DateFormat.SHORT)
private fun hm(t: Long) = timeFmt.format(Date(t))

// ============================ LIVE TV ============================

/**
 * TiviMate-style Live TV: groups | channels with a mini guide | preview window + now/next.
 * Light on purpose for Fire TV Sticks: one preview player, lazy lists with stable keys, guide lookups
 * by binary search, the clock ticks once a minute, and the big composable reads almost no state
 * (focus moves only recompose the row that changed and the preview pane).
 */
@Composable
fun LiveTab(vm: AppViewModel) {
    val catalog by Graph.catalog.catalog.collectAsState()
    val state by Graph.store.state.collectAsState()
    val guide by Graph.epg.guide.collectAsState()
    val p = vm.profile
    val order = state.settings.liveChannelOrder
    val base = remember(catalog, p) { Graph.library.live(p) }
    val favs = p?.let { state.profileData[it.id]?.favorites }.orEmpty()
    val showProvider = state.settings.showProviderCategories
    val ctrl = remember(vm) { LiveController(vm) }
    // TiviMate-style: groups by country (Canada, United States, UK…); the selected country opens up
    // to show its own categories underneath. Falls back to News/Sports/… if the playlist has no countries.
    val byCountryWanted = state.settings.liveGroupMode != "type"
    // Sorting thousands of channels into countries/types is too slow for the main thread on a Fire Stick
    // (it froze and crashed the app). Do it in the background: drop separator/placeholder entries, apply the
    // ⇅ order (and the smart network order for "Provider"), find the countries. Until it's ready, show the
    // playlist as it is with just Favorites / All.
    val prep by produceState(LivePrep.cached(catalog, p, order), catalog, p, order) {
        if (value?.matches(catalog, p, order) == true) return@produceState
        LivePrep.cached(catalog, p, order)?.let { value = it; return@produceState }
        value = withContext(Dispatchers.Default) {
            runCatching { LivePrep.build(base, order, catalog, p) }
                .getOrElse { LivePrep(catalog, p, order, base, emptyMap(), false) }
        }
    }
    // Only set once *this* channel list has been prepared (never sorts on the main thread after a playlist refresh).
    val ready = prep?.takeIf { it.matches(catalog, p, order) }
    val channels = ready?.channels ?: base
    val smart = ready?.smart ?: emptyMap()
    val sortReady = ready != null
    val countriesFound = ready?.hasCountries == true
    val sortingCountries = byCountryWanted && !sortReady
    val byCountry = byCountryWanted && countriesFound
    val expanded = if (byCountry) ctrl.expandedCountry else null
    val sportsOpen = ctrl.sportsOpen
    val groups = remember(channels, showProvider, byCountry, expanded, sortingCountries, sportsOpen) {
        // While countries are still being worked out, show just Favorites / All rather than flashing the type list.
        if (sortingCountries) listOf(GROUP_FAVORITES, GROUP_ALL) else liveGroups(channels, showProvider, byCountry, expanded, sportsOpen)
    }
    val counts = remember(channels, favs, showProvider, byCountry, expanded) { groupCounts(channels, favs, showProvider, byCountry, expanded) }
    val numbers = remember(channels) { channelNumbers(channels) }
    val byNumber = remember(channels, numbers) { numbersToChannels(channels, numbers) }

    val group = ctrl.group.takeIf { it in groups } ?: GROUP_ALL
    // Offline channels (see ChannelHealth): dimmed everywhere, hidden from lists except Favorites while the
    // setting is on. The channel under the focus is never pulled out from under it; it just dims.
    LaunchedEffect(Unit) { Graph.health.refresh() }
    val dead by Graph.health.dead.collectAsState()
    val hideDead = state.settings.hideDeadChannels
    val showHidden = ctrl.showHidden
    val all = remember(group, channels, favs, smart) { filterGroup(channels, favs, group, smart) }
    val hidden = remember(dead, hideDead, showHidden, group) {
        if (hideDead && !showHidden) dead - setOfNotNull(LiveMemory.focusKey) else emptySet()
    }
    val shown = remember(all, hidden, group) { applyHidden(all, group, hidden) }
    val offlineInGroup = remember(all, dead, hideDead, group) {
        if (!hideDead || group == GROUP_FAVORITES || dead.isEmpty()) 0 else all.count { it.key in dead }
    }
    val clock = rememberMinuteClock()
    val focusManager = LocalFocusManager.current
    SideEffect {
        ctrl.channels = channels
        ctrl.favs = favs
        ctrl.shown = shown
        ctrl.byNumber = byNumber
        ctrl.smart = smart
        ctrl.hideDead = hideDead
        ctrl.moveLeft = { focusManager.moveFocus(FocusDirection.Left) }
    }
    // A fresh list position per group, starting near the remembered channel.
    val listState = key(group) { rememberLazyListState(initialFirstVisibleItemIndex = initialIndexFor(shown, LiveMemory.focusKey)) }

    Box(Modifier.fillMaxSize().onPreviewKeyEvent { ctrl.onKey(it) }) {
        Row(Modifier.fillMaxSize().padding(top = 18.dp, end = 18.dp)) {
            GroupsPane(
                ctrl, groups, counts, group,
                Modifier.panelSlide().width(160.dp).fillMaxHeight().background(GoldTokens.Panel.copy(alpha = 0.88f), GoldTokens.ShapeM),
                modeLabel = when {
                    sortingCountries -> "Sorting by country…"
                    countriesFound -> if (byCountry) "⇄  By type" else "⇄  By country"
                    else -> null
                },
                orderLabel = when (order) { "number" -> "⇅  Order: Number"; "az" -> "⇅  Order: A–Z"; else -> "⇅  Order: Smart" }, // "provider": playlist order, grouped by network inside a country's sections
                onToggleOrder = {
                    val next = when (order) { "provider" -> "number"; "number" -> "az"; else -> "provider" }
                    Graph.store.updateSettings { it.copy(liveChannelOrder = next) }
                },
                onToggleMode = {
                    val next = if (byCountry) "type" else "country"
                    Graph.store.updateSettings { it.copy(liveGroupMode = next) }
                    ctrl.selectGroup(GROUP_ALL, enterList = false)
                },
            )
            Spacer(Modifier.width(8.dp))
            ChannelsPane(
                ctrl, group, shown, numbers, favs, guide, clock, listState,
                Modifier.weight(1f).fillMaxHeight().panelSlide(),
                dead = dead, offlineInGroup = offlineInGroup,
                onToggleHidden = {
                    val showing = !ctrl.showHidden
                    ctrl.showHidden = showing
                    // Land on something sensible: the first offline channel when showing them, the last
                    // working channel when hiding them again (the toggle row itself jumps around).
                    ctrl.pendingFocus = if (showing) all.firstOrNull { it.key in dead }?.key
                    else (all.firstOrNull { it.key == LiveMemory.focusKey && it.key !in dead } ?: all.lastOrNull { it.key !in dead })?.key
                },
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.width(270.dp).fillMaxHeight()) {
                LivePreviewPane(
                    ctrl, vm, clock, guide, numbers,
                    isListScrolling = { listState.isScrollInProgress },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
                if (state.multiView.isNotEmpty()) {
                    TvButton("⊞  Multi-view (${state.multiView.size})", { vm.push(Screen.MultiView) }, Modifier.padding(vertical = 10.dp))
                }
            }
        }
        NumberEntry(ctrl)
    }
    GroupDwell(ctrl)
    ctrl.actionsFor?.let { ch ->
        ChannelActions(vm, ch, onDismiss = {
            ctrl.actionsFor = null
            // Put focus back on the channel, or on its neighbour if it just left Favorites
            // (vm.isFavorite reads the store directly, so it is already up to date here).
            val list = ctrl.shown
            val i = list.indexOfFirst { it.key == ch.key }
            val gone = i < 0 || (ctrl.group == GROUP_FAVORITES && !vm.isFavorite(ch.key))
            ctrl.pendingFocus = if (!gone) ch.key else (list.getOrNull(i + 1) ?: list.getOrNull(i - 1))?.key
        }, onWatch = { ctrl.play(ch) })
    }
    ctrl.groupActionsFor?.let { g ->
        GroupCheckDialog(
            vm, g, remember(g, channels, favs) { filterGroup(channels, favs, g) },
            onBeforeStart = {
                runCatching { ctrl.previewPlayer?.stop() }
                ctrl.previewKey = null
            },
            onDismiss = {
                ctrl.groupActionsFor = null
                ctrl.previewNonce++ // bring the preview back if the check stopped it
            },
        )
    }
}

/**
 * Back from full screen: the groups and channels slide in from the left while the picture shrinks into
 * the preview (LiveHandoff.progress, 1 when nothing is animating). Read in the draw phase only. The
 * preview column is left alone: it holds a SurfaceView, which must not sit under a moving layer.
 */
private fun Modifier.panelSlide(): Modifier = graphicsLayer {
    translationX = -(1f - LiveHandoff.progress) * 36.dp.toPx()
}

/** Resting on a group for a moment shows its channels (TiviMate behaviour) without pressing OK. */
@Composable
private fun GroupDwell(ctrl: LiveController) {
    val g = ctrl.focusedGroup
    LaunchedEffect(g) {
        if (g == null) return@LaunchedEffect
        delay(GROUP_DWELL_MS)
        ctrl.selectGroup(g, enterList = false)
    }
}

/** Typed channel number: overlay, and after a pause jump to that channel (OK plays it at once). */
@Composable
private fun BoxScope.NumberEntry(ctrl: LiveController) {
    val typed = ctrl.typed
    LaunchedEffect(typed) {
        if (typed.isEmpty()) return@LaunchedEffect
        delay(NUMBER_TIMEOUT_MS)
        ctrl.commitNumber(andPlay = false)
    }
    NumberOverlay(
        typed, typed.toIntOrNull()?.let { ctrl.byNumber[it] },
        Modifier.align(Alignment.TopCenter).padding(top = 48.dp),
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun GroupsPane(
    ctrl: LiveController,
    groups: List<String>,
    counts: Map<String, Int>,
    selected: String,
    modifier: Modifier,
    modeLabel: String? = null,
    onToggleMode: () -> Unit = {},
    orderLabel: String? = null,
    onToggleOrder: () -> Unit = {},
) {
    val registry = remember { FocusRegistry() }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (groups.indexOf(selected) - 3).coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    // Key of the row under the focus in this pane (a group, or one of the two switch rows). Plain holder:
    // only the key handler reads it.
    val focusedRow = remember { arrayOfNulls<String>(1) }
    val switchRows = listOfNotNull(MODE_ROW_KEY.takeIf { modeLabel != null }, ORDER_ROW_KEY.takeIf { orderLabel != null })
    LazyColumn(
        modifier
            .onFocusChanged {
                if (it.hasFocus) ctrl.pane = Pane.GROUPS
                else {
                    if (ctrl.pane == Pane.GROUPS) ctrl.pane = Pane.NONE
                    ctrl.focusedGroup = null
                    focusedRow[0] = null
                }
            }
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val fg = ctrl.focusedGroup
                // Right before the dwell has switched groups: switch now and enter the new group's list.
                if (e.key == Key.DirectionRight && fg != null && fg != ctrl.group) {
                    ctrl.selectGroup(fg, enterList = true)
                    return@onPreviewKeyEvent true
                }
                // Wrap-around: Up on the top row jumps to the last group, Down on the last group to the top.
                // A fresh press only; holding the key stops at the end.
                val up = e.key == Key.DirectionUp
                val down = e.key == Key.DirectionDown
                if ((!up && !down) || groups.isEmpty()) return@onPreviewKeyEvent false
                val cur = focusedRow[0] ?: return@onPreviewKeyEvent false
                val top = switchRows.firstOrNull() ?: groups.first()
                val atTop = up && cur == top
                val atBottom = down && cur == groups.last()
                if (!atTop && !atBottom) return@onPreviewKeyEvent false
                if (e.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                val target = if (atTop) groups.last() else top
                val index = if (atTop) switchRows.size + groups.size - 1 else 0
                scope.launch {
                    if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) listState.scrollToItem(index)
                    repeat(10) {
                        registry[target]?.let { r -> runCatching { r.requestFocus() } }
                        withFrameNanos { }
                        if (focusedRow[0] == target) return@launch
                    }
                }
                true
            }
            // Entering the pane lands on the selected group, not on whatever row is nearest.
            .focusProperties { enter = { registry[ctrl.group] ?: FocusRequester.Default } }
            .focusGroup(),
        state = listState,
        contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 24.dp),
    ) {
        if (modeLabel != null) {
            item(key = MODE_ROW_KEY) {
                ModeRow(modeLabel, onToggleMode, registry, MODE_ROW_KEY) { ctrl.focusedGroup = null; focusedRow[0] = MODE_ROW_KEY }
            }
        }
        if (orderLabel != null) {
            item(key = ORDER_ROW_KEY) {
                ModeRow(orderLabel, onToggleOrder, registry, ORDER_ROW_KEY) { ctrl.focusedGroup = null; focusedRow[0] = ORDER_ROW_KEY }
            }
        }
        items(groups, key = { it }) { g ->
            GroupRow(
                group = g,
                count = counts[g] ?: 0,
                selected = g == selected,
                registry = registry,
                onFocused = { ctrl.focusedGroup = it; focusedRow[0] = it },
                onClick = {
                    when {
                        isCountryGroup(it) -> ctrl.toggleCountry(it)
                        hasSportsLevel(it) -> ctrl.toggleSports(it)
                        else -> ctrl.selectGroup(it, enterList = true)
                    }
                },
                onLongClick = { ctrl.groupActionsFor = it },
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ChannelsPane(
    ctrl: LiveController,
    group: String,
    shown: List<CatalogItem>,
    numbers: Map<String, Int>,
    favs: Set<String>,
    guide: Map<String, List<Programme>>,
    clock: State<Long>,
    listState: LazyListState,
    modifier: Modifier,
    dead: Set<String> = emptySet(),
    offlineInGroup: Int = 0,
    onToggleHidden: () -> Unit = {},
) {
    val registry = remember { FocusRegistry() }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                groupLabel(group).trim(), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium,
                color = GoldTokens.TextHi, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text("  ${shown.size}", fontSize = 13.sp, color = GoldTokens.TextFaint, style = TabularNumbers)
        }
        Text(
            "OK watch · hold OK options · 0–9 channel number · hold OK on a group to check it",
            Modifier.padding(start = 6.dp, bottom = 8.dp), fontSize = 11.sp, color = GoldTokens.TextFaint, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (shown.isEmpty() && offlineInGroup == 0) {
            Centered(
                if (group == GROUP_FAVORITES) "No favourite channels yet.\nHold OK on a channel to add it." else "No channels here",
            )
        } else {
            LazyColumn(
                Modifier.fillMaxSize()
                    .background(GoldTokens.Panel.copy(alpha = 0.55f), GoldTokens.ShapeM)
                    .onFocusChanged {
                        if (it.hasFocus) ctrl.pane = Pane.CHANNELS
                        else if (ctrl.pane == Pane.CHANNELS) ctrl.pane = Pane.NONE
                    }
                    // Up on the first channel → last, Down on the last row → first (Left/Right untouched).
                    .onPreviewKeyEvent { ctrl.wrapChannels(it, shown, offlineInGroup > 0) }
                    // Entering the list (Right from groups, Left from the preview) lands on the last channel.
                    .focusProperties { enter = { ctrl.channelEnter(registry, listState) } }
                    .focusGroup(),
                state = listState,
                contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(shown, key = { it.key }, contentType = { 0 }) { ch ->
                    ChannelRow(
                        ch = ch,
                        number = numbers[ch.key],
                        guide = guide,
                        clock = clock,
                        fav = ch.key in favs,
                        previewing = ctrl.previewKey == ch.key,
                        registry = registry,
                        onFocused = { ctrl.onChannelFocused(it) },
                        onClick = { ctrl.choose(it) },
                        onLongClick = { ctrl.openActions(it) },
                        offline = ch.key in dead,
                    )
                }
                if (offlineInGroup > 0) {
                    if (shown.isEmpty()) item(key = "\u0000all-offline", contentType = 2) {
                        Text(
                            "Every channel here is marked offline.", Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                            fontSize = 13.sp, color = GoldTokens.TextDim,
                        )
                    }
                    item(key = HIDDEN_TOGGLE_KEY, contentType = 1) {
                        HiddenToggleRow(
                            offlineInGroup, ctrl.showHidden, registry, onToggleHidden,
                            onFocused = { ctrl.rowFocusKey = HIDDEN_TOGGLE_KEY },
                        )
                    }
                }
            }
        }
    }

    // Move focus to a channel on request: number jump, group OK, Back from full screen, dialog closed.
    val pending = ctrl.pendingFocus
    LaunchedEffect(pending, shown) {
        val k = pending ?: return@LaunchedEffect
        val index = shown.indexOfFirst { it.key == k }
        if (index < 0) { ctrl.pendingFocus = null; return@LaunchedEffect }
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            listState.scrollToItem((index - 2).coerceAtLeast(0))
        }
        ctrl.rowFocusKey = null
        // The row may need a frame or two to be composed and attached; give up quietly after that.
        repeat(12) { attempt ->
            // Layout info can be a frame old when the list itself just changed (hidden channels shown/hidden).
            if (attempt == 3 && registry[k] == null) listState.scrollToItem((index - 2).coerceAtLeast(0))
            registry[k]?.let { r -> runCatching { r.requestFocus() } }
            withFrameNanos { }
            // Pane check too: the menu rail grabs focus when the main screen comes back, after which we win.
            if (ctrl.rowFocusKey == k && ctrl.pane == Pane.CHANNELS) { ctrl.pendingFocus = null; return@LaunchedEffect }
        }
        ctrl.pendingFocus = null
    }
}

@Composable
fun ChannelActions(vm: AppViewModel, ch: CatalogItem, onDismiss: () -> Unit, onWatch: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val state by Graph.store.state.collectAsState()
    val (cur, _) = remember(ch.key) { Graph.epg.nowAndNext(ch.key) }
    val first = remember { FocusRequester() }
    // The dialog opens while OK is still held on the channel (hold OK = options). Ignore that hold's repeats
    // and its release until a fresh press arrives; they used to press the first button ("Watch") or, after the
    // list changed, whatever button had the focus.
    val armed = remember(ch.key) { booleanArrayOf(false) }
    // Each choice acts once: a second click from a quick double press can't toggle a favourite back.
    val done = remember(ch.key) { booleanArrayOf(false) }
    fun once(action: () -> Unit): () -> Unit = { if (!done[0]) { done[0] = true; action() } }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(460.dp).background(GoldTokens.Elevated, GoldTokens.ShapeL).border(1.dp, GoldTokens.Line, GoldTokens.ShapeL)
                .onPreviewKeyEvent { e ->
                    if (armed[0]) false
                    else if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) { armed[0] = true; false }
                    else true
                }
                .padding(22.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(ch.title, style = MaterialTheme.typography.titleLarge, color = GoldTokens.TextHi)
            cur?.let { Text("Now: ${it.title} (until ${hm(it.stop)})", color = GoldTokens.TextDim) }
            TvButton("▶  Watch", once { onDismiss(); if (onWatch != null) onWatch() else vm.playLive(ch) }, Modifier.focusRequester(first), primary = true)
            if (cur != null && ch.archiveDays > 0) TvButton("⟲  Start this show over", once { onDismiss(); vm.playCatchup(ch, cur) })
            // Label read once when the dialog opens: it doesn't flip under the focus while the dialog closes.
            val isFav = remember(ch.key) { vm.isFavorite(ch.key) }
            TvButton(if (isFav) "Remove from favorites" else "♥  Add to favorites", once {
                vm.toggleFavorite(ch.key)
                vm.say(if (isFav) "Removed from favorites" else "Added to favorites")
                onDismiss()
            })
            val inMv = ch.key in state.multiView
            TvButton(if (inMv) "Remove from multi-view" else "⊞  Add to multi-view", once {
                Graph.store.update { s ->
                    s.copy(multiView = if (inMv) s.multiView - ch.key else (s.multiView + ch.key).takeLast(4))
                }
                vm.say(if (inMv) "Removed from multi-view" else "Added to multi-view (max 4)")
                onDismiss()
            })
            if (cur != null) TvButton("●  Record this show", once {
                Recorder.schedule(ctx, ch, cur.title, System.currentTimeMillis(), cur.stop + 120_000); vm.say("Recording ${cur.title}"); onDismiss()
            })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(30, 60, 120).forEach { m ->
                    TvButton("● ${m}m", once { Recorder.recordNow(ctx, ch, m); vm.say("Recording for $m minutes"); onDismiss() })
                }
            }
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { first.requestFocus() }
        }
    }
}

// ============================ TV GUIDE ============================

private val GuideCatchupGreen = Color(0xFF6AE08A)
private val MIN_WIDTH: Dp = 3.dp   // 180 min x 3dp = 540dp, fits beside the menu and channel names
private const val WINDOW_MIN = 180

@Composable
fun GuideTab(vm: AppViewModel) {
    val lib = Graph.library
    val catalog by Graph.catalog.catalog.collectAsState()
    val guide by Graph.epg.guide.collectAsState()
    val loading by Graph.epg.loading.collectAsState()
    val now by rememberMinuteClock()
    val p = vm.profile
    var start by remember { mutableStateOf(now - now % 1_800_000L) }
    val end = start + WINDOW_MIN * 60_000L
    var group by remember { mutableStateOf("All") }
    val focused = remember { mutableStateOf<Pair<CatalogItem, Programme>?>(null) }
    var recordAsk by remember { mutableStateOf<Pair<CatalogItem, Programme>?>(null) }
    val ctx = LocalContext.current

    val channels = remember(catalog, guide, p, group) {
        lib.live(p).filter { guide.containsKey(it.key) && (group == "All" || it.genres.firstOrNull() == group) }
    }
    if (guide.isEmpty()) {
        val guideStatus by Graph.epg.status.collectAsState()
        Centered(
            if (loading) "Loading TV guide…"
            else "No guide data. " + (guideStatus ?: "Add an EPG/XMLTV URL to your playlist under Settings → Playlists, then press Load TV guide now."),
        )
        return
    }

    Column(Modifier.fillMaxSize().padding(top = 20.dp)) {
        GuideInfo(focused)
        LazyRow(contentPadding = PaddingValues(horizontal = 24.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Chip("◀ Earlier", false, { start -= 3_600_000L }) }
            item { Chip("Now", false, { start = now - now % 1_800_000L }) }
            item { Chip("Later ▶", false, { start += 3_600_000L }) }
            items(listOf("All") + GenreClassifier.LIVE_GROUPS) { g -> Chip(g, group == g, { group = g }) }
        }
        // Time ruler
        Row(Modifier.padding(start = 24.dp + 150.dp)) {
            for (i in 0 until WINDOW_MIN / 30) {
                Text(hm(start + i * 1_800_000L), Modifier.width(MIN_WIDTH * 30), color = GoldTokens.TextDim, fontSize = 12.sp, style = TabularNumbers)
            }
        }
        LazyColumn(contentPadding = PaddingValues(start = 24.dp, bottom = 40.dp)) {
            items(channels, key = { it.key }, contentType = { 0 }) { ch ->
                GuideRow(
                    ch, guide, start, end, now, catchup = remember(ch) { Catchup.supported(ch) },
                    onFocused = { pr -> focused.value = ch to pr },
                    onClick = { pr ->
                        when {
                            now in pr.start until pr.stop -> vm.playLive(ch, channels)
                            pr.stop <= now ->
                                if (!Catchup.supported(ch) || Catchup.playable(ch, pr, now)) vm.playCatchup(ch, pr)
                                else vm.say("This programme is older than the channel's ${ch.archiveDays}-day archive")
                            else -> recordAsk = ch to pr
                        }
                    },
                )
            }
        }
    }

    recordAsk?.let { (ch, pr) ->
        Dialog(onDismissRequest = { recordAsk = null }) {
            Column(
                Modifier.width(420.dp).background(GoldTokens.Elevated, GoldTokens.ShapeL).border(1.dp, GoldTokens.Line, GoldTokens.ShapeL).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(pr.title, style = MaterialTheme.typography.titleLarge, color = GoldTokens.TextHi)
                Text("${ch.title} · ${hm(pr.start)}–${hm(pr.stop)}", color = GoldTokens.TextDim)
                TvButton("●  Record", {
                    Recorder.schedule(ctx, ch, pr.title, pr.start - 60_000, pr.stop + 180_000)
                    vm.say("Recording scheduled. Keep the device on standby, not unplugged.")
                    recordAsk = null
                }, primary = true)
                TvButton("Cancel", { recordAsk = null })
            }
        }
    }
}

/** Details of the focused programme. Its own scope, so moving through the grid doesn't recompose the grid. */
@Composable
private fun GuideInfo(focused: MutableState<Pair<CatalogItem, Programme>?>) {
    Column(Modifier.padding(horizontal = 24.dp).height(92.dp)) {
        focused.value?.let { (ch, pr) ->
            Text(pr.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${ch.title} · ${hm(pr.start)}–${hm(pr.stop)}", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                val now = System.currentTimeMillis()
                if (pr.stop <= now) {
                    val replay = Catchup.playable(ch, pr, now)
                    Text(
                        when {
                            replay -> "   ⟲ OK = watch from the start"
                            Catchup.supported(ch) -> "   Older than this channel's catch-up archive"
                            else -> "   No catch-up on this channel"
                        },
                        color = if (replay) GuideCatchupGreen else Color.White.copy(alpha = 0.4f), fontSize = 13.sp,
                    )
                }
            }
            Text(pr.desc ?: "", color = GoldTokens.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
        }
    }
}

/** One guide row: only the programmes inside the visible window (binary search, not the full list). */
@Composable
private fun GuideRow(
    ch: CatalogItem,
    guide: Map<String, List<Programme>>,
    start: Long,
    end: Long,
    now: Long,
    onFocused: (Programme) -> Unit,
    onClick: (Programme) -> Unit,
    catchup: Boolean = false,
) {
    // `guide` is a key only: a new guide map means new programmes.
    val progs = remember(ch.key, guide, start, end) { Graph.epg.programmesBetween(ch.key, start, end) }
    val archiveFrom = if (catchup) Catchup.windowStart(ch, now) else Long.MAX_VALUE
    Row(Modifier.height(54.dp).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(146.dp).padding(end = 8.dp)) {
            Text(ch.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (catchup) CatchupBadge()
        }
        Spacer(Modifier.width(4.dp))
        var cursor = start
        progs.forEach { pr ->
            val s = maxOf(pr.start, start)
            val e = minOf(pr.stop, end)
            if (e > cursor) {
                val from = maxOf(s, cursor)
                if (from > cursor) Spacer(Modifier.width(MIN_WIDTH * ((from - cursor) / 60_000L).toInt()))
                val w = MIN_WIDTH * ((e - from) / 60_000L).toInt().coerceAtLeast(2)
                val isNow = now in pr.start until pr.stop
                val past = pr.stop <= now
                // Past programmes still in the provider's archive can be played (OK → catch-up).
                val replay = past && pr.start >= archiveFrom
                Focusable(
                    onClick = { onClick(pr) },
                    modifier = Modifier.width(w).fillMaxHeight().padding(end = 2.dp),
                    onFocused = { onFocused(pr) }, focusScale = 1f, shape = RoundedCornerShape(4.dp),
                ) { f ->
                    val accent = MaterialTheme.colorScheme.primary
                    Box(
                        Modifier.fillMaxSize()
                            .then(
                                if (f) Modifier.background(GoldTokens.accentBrush(accent))
                                else Modifier.background(
                                    when {
                                        isNow -> accent.copy(alpha = 0.22f)
                                        replay -> GuideCatchupGreen.copy(alpha = 0.12f)
                                        past -> Color.White.copy(alpha = 0.03f)
                                        else -> Color.White.copy(alpha = 0.07f)
                                    },
                                ),
                            )
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            if (replay) "⟲ ${pr.title}" else pr.title,
                            color = when {
                                f -> GoldTokens.onAccent(accent)
                                past && !replay -> GoldTokens.TextFaint
                                else -> GoldTokens.TextHi
                            },
                            maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                        )
                    }
                }
                cursor = e
            }
        }
    }
}

// ============================ RECORDINGS ============================

@Composable
fun RecordingsTab(vm: AppViewModel) {
    val ctx = LocalContext.current
    val state by Graph.store.state.collectAsState()
    val recs = state.recordings.sortedByDescending { it.startAt }
    Column(Modifier.fillMaxSize().padding(32.dp)) {
        Text("Recordings", style = MaterialTheme.typography.headlineMedium, color = GoldTokens.TextHi)
        Text("Record from Live TV (hold OK on a channel) or schedule from the TV Guide.", color = GoldTokens.TextDim, fontSize = 13.sp)
        VSpace(16.dp)
        if (recs.isEmpty()) Centered("No recordings yet")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(recs, key = { it.id }) { r ->
                Row(
                    Modifier.fillMaxWidth().background(GoldTokens.Raised.copy(alpha = 0.85f), GoldTokens.ShapeM)
                        .border(1.dp, GoldTokens.Line, GoldTokens.ShapeM).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(r.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                        Text(
                            "${df.format(Date(r.startAt))} – ${hm(r.endAt)} · ${r.status.name.lowercase().replaceFirstChar { it.uppercase() }}" +
                                (r.error?.let { " ($it)" } ?: ""),
                            color = when (r.status) {
                                RecStatus.RECORDING -> Color(0xFFFF6B6B)
                                RecStatus.FAILED -> Color(0xFFFF8A80)
                                else -> GoldTokens.TextDim
                            }, fontSize = 13.sp,
                        )
                    }
                    if (r.status == RecStatus.DONE || r.status == RecStatus.RECORDING) TvButton("▶ Play", { vm.playRecording(r) })
                    if (r.status == RecStatus.RECORDING || r.status == RecStatus.SCHEDULED) TvButton("Stop", { Recorder.cancel(ctx, r.id) })
                    TvButton("Delete", { Recorder.delete(ctx, r.id) })
                }
            }
        }
    }
}

/** List keys of the two switch rows at the top of the groups list (can't clash with group names). */
private const val MODE_ROW_KEY = "\u0000group-mode"
private const val ORDER_ROW_KEY = "\u0000group-order"

/** "By type / By country" (and "Order") switch at the top of the groups list. */
@Composable
private fun ModeRow(label: String, onClick: () -> Unit, registry: FocusRegistry, key: String, onFocused: () -> Unit) {
    val requester = rememberRegisteredRequester(registry, key)
    Focusable(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp).focusRequester(requester),
        onFocused = onFocused,
        shape = GoldTokens.ShapeS,
        focusScale = 1f,
    ) { focused ->
        Text(
            label,
            Modifier.fillMaxWidth()
                .background(if (focused) GoldTokens.focusFill(MaterialTheme.colorScheme.primary) else Color.White.copy(alpha = 0.05f))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            fontSize = 12.sp,
            color = if (focused) GoldTokens.TextHi else GoldTokens.TextDim,
            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}
