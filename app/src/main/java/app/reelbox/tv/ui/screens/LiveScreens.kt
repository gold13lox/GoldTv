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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import app.reelbox.tv.data.Catalog
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.Catchup
import app.reelbox.tv.data.GenreClassifier
import app.reelbox.tv.data.Kind
import app.reelbox.tv.data.Profile
import app.reelbox.tv.data.Programme
import app.reelbox.tv.data.RecStatus
import app.reelbox.tv.data.Recorder
import app.reelbox.tv.data.Reminders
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
import app.reelbox.tv.ui.screens.live.GROUP_RECENT
import app.reelbox.tv.ui.screens.live.GroupActionRow
import app.reelbox.tv.ui.screens.live.GroupOrder
import app.reelbox.tv.ui.screens.live.LiveOptionsDialog
import app.reelbox.tv.ui.screens.live.OPTIONS_ROW_KEY
import app.reelbox.tv.ui.screens.live.arrangeGroups
import app.reelbox.tv.ui.screens.live.countryGroup
import app.reelbox.tv.ui.screens.live.groupLevel
import app.reelbox.tv.ui.screens.live.groupTitle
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
import app.reelbox.tv.ui.Tab
import app.reelbox.tv.ui.screens.live.SEARCH_ROW_KEY
import app.reelbox.tv.ui.screens.live.hasSportsLevel
import app.reelbox.tv.ui.screens.live.hasThirdLevel
import app.reelbox.tv.ui.screens.live.sectionOf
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
    // channel order (and the smart network order for "Smart"), find the countries. Until it's ready, show the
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
    val sportsOpen = ctrl.openSection
    // Favourite channels in the order the user gave them (a set compares equal whatever its order, so the
    // key is the list), and the channels watched last, newest first.
    val favKeys = favs.toList()
    val favList = remember(favKeys, catalog, p) { liveItems(favKeys, catalog, p) }
    val recentKeys = state.settings.recentChannels
    val recents = remember(recentKeys, catalog, p) { liveItems(recentKeys, catalog, p) }
    val hasRecent = recents.isNotEmpty()
    val rawGroups = remember(channels, showProvider, byCountry, expanded, sortingCountries, sportsOpen) {
        // While countries are still being worked out, show just Favorites / All rather than flashing the type list.
        if (sortingCountries) listOf(GROUP_FAVORITES, GROUP_ALL) else liveGroups(channels, showProvider, byCountry, expanded, sportsOpen)
    }
    // Display order: Favorites, Recent, All, then Canada, United States, United Kingdom… (English first).
    val groups = remember(rawGroups, hasRecent) { arrangeGroups(rawGroups, hasRecent) }
    val counts = remember(channels, favs, showProvider, byCountry, expanded, favList.size, recents.size) {
        groupCounts(channels, favs, showProvider, byCountry, expanded) + mapOf(GROUP_FAVORITES to favList.size, GROUP_RECENT to recents.size)
    }
    val numbers = remember(channels) { channelNumbers(channels) }
    val byNumber = remember(channels, numbers) { numbersToChannels(channels, numbers) }

    val group = ctrl.group.takeIf { it in groups } ?: GROUP_ALL
    // Offline channels (see ChannelHealth): dimmed everywhere, hidden from lists except Favorites while the
    // setting is on. The channel under the focus is never pulled out from under it; it just dims.
    LaunchedEffect(Unit) { Graph.health.refresh() }
    val dead by Graph.health.dead.collectAsState()
    val hideDead = state.settings.hideDeadChannels
    val showHidden = ctrl.showHidden
    val ownList = group == GROUP_FAVORITES || group == GROUP_RECENT
    val filtered = remember(group, channels, favs, smart) {
        if (group == GROUP_FAVORITES || group == GROUP_RECENT) emptyList() else filterGroup(channels, favs, group, smart)
    }
    val all = when (group) {
        GROUP_FAVORITES -> favList
        GROUP_RECENT -> recents
        else -> filtered
    }
    val hidden = remember(dead, hideDead, showHidden, group) {
        if (hideDead && !showHidden) dead - setOfNotNull(LiveMemory.focusKey) else emptySet()
    }
    val shown = remember(all, hidden, group) { if (group == GROUP_RECENT) all else applyHidden(all, group, hidden) }
    val offlineInGroup = remember(all, dead, hideDead, group) {
        if (!hideDead || ownList || dead.isEmpty()) 0 else all.count { it.key in dead }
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
    val okFullScreen = state.settings.liveOkFullScreen
    /** Bumped to put the focus back on the selected group (after the options dialog changed the list). */
    var refocusGroups by remember { mutableIntStateOf(0) }
    /** The options dialog moved on to "check this group". */
    var checking by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().onPreviewKeyEvent { ctrl.onKey(it) }) {
        Row(Modifier.fillMaxSize().padding(top = 18.dp, end = 18.dp)) {
            GroupsPane(
                ctrl, groups, counts, group,
                Modifier.panelSlide().width(184.dp).fillMaxHeight().background(GoldTokens.Panel.copy(alpha = 0.88f), GoldTokens.ShapeM),
                status = if (sortingCountries) "Sorting channels by country…" else null,
                refocus = refocusGroups,
                onEnterGroup = { g ->
                    // Show the group's channels and put the focus on one of them. Favorites and Recent have
                    // their own lists (and Recent always starts at the channel watched last).
                    when (g) {
                        GROUP_RECENT -> {
                            ctrl.selectGroup(g, enterList = false)
                            ctrl.pendingFocus = recents.firstOrNull()?.key
                        }
                        GROUP_FAVORITES -> {
                            ctrl.selectGroup(g, enterList = false)
                            ctrl.pendingFocus = (favList.firstOrNull { it.key == LiveMemory.focusKey } ?: favList.firstOrNull())?.key
                        }
                        else -> ctrl.selectGroup(g, enterList = true)
                    }
                },
                onOptions = { ctrl.groupActionsFor = group },
                onSearch = { vm.tab = Tab.SEARCH },
            )
            Spacer(Modifier.width(8.dp))
            // TiviMate-style: the picture and what's on (now + coming up) across the top, compact channel rows below.
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(Modifier.fillMaxWidth().height(178.dp)) {
                    LivePreviewPane(
                        ctrl, vm, clock, guide, numbers,
                        isListScrolling = { listState.isScrollInProgress },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    if (state.multiView.isNotEmpty()) {
                        TvButton("⊞  Multi-view (${state.multiView.size})", { vm.push(Screen.MultiView) }, Modifier.padding(start = 10.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                ChannelsPane(
                    ctrl, group, shown, numbers, favs, guide, clock, listState,
                    Modifier.weight(1f).fillMaxWidth().panelSlide(),
                    dead = dead, offlineInGroup = offlineInGroup,
                    okFullScreen = okFullScreen,
                    emptyText = when {
                        channels.isEmpty() && !sortReady -> "Loading channels…"
                        channels.isEmpty() -> "This playlist has no live channels.\nCheck it under Settings → Playlists."
                        group == GROUP_FAVORITES -> "No favourite channels yet.\nHold OK on any channel, then choose \"Add to favorites\"."
                        group == GROUP_RECENT -> "Channels you watch show up here."
                        else -> "No channels in this group.\nPress Left and pick another group."
                    },
                    onToggleHidden = {
                        val showing = !ctrl.showHidden
                        ctrl.showHidden = showing
                        // Land on something sensible: the first offline channel when showing them, the last
                        // working channel when hiding them again (the toggle row itself jumps around).
                        ctrl.pendingFocus = if (showing) all.firstOrNull { it.key in dead }?.key
                        else (all.firstOrNull { it.key == LiveMemory.focusKey && it.key !in dead } ?: all.lastOrNull { it.key !in dead })?.key
                    },
                )
            }
        }
        NumberEntry(ctrl)
    }
    GroupDwell(ctrl)
    ctrl.actionsFor?.let { ch ->
        val favIndex = if (group == GROUP_FAVORITES) favList.indexOfFirst { it.key == ch.key } else -1
        ChannelActions(
            vm, ch,
            onDismiss = {
                ctrl.actionsFor = null
                // Put focus back on the channel, or on its neighbour if it just left Favorites
                // (vm.isFavorite reads the store directly, so it is already up to date here).
                val list = ctrl.shown
                val i = list.indexOfFirst { it.key == ch.key }
                val gone = i < 0 || (ctrl.group == GROUP_FAVORITES && !vm.isFavorite(ch.key))
                ctrl.pendingFocus = if (!gone) ch.key else (list.getOrNull(i + 1) ?: list.getOrNull(i - 1))?.key
            },
            onWatch = { ctrl.play(ch) },
            // In Favorites the channel can be moved up and down (the order is yours, whatever the Order setting).
            onMove = if (favIndex >= 0 && p != null && favList.size > 1) {
                { dir: Int -> moveFavorite(p.id, ch.key, dir, favList) }
            } else null,
            position = if (favIndex >= 0) "Place ${favIndex + 1} of ${favList.size} in Favorites" else null,
        )
    }
    ctrl.groupActionsFor?.let { g ->
        if (checking) {
            val toCheck = remember(g, channels, favs, favList, recents) {
                when (g) {
                    GROUP_FAVORITES -> favList
                    GROUP_RECENT -> recents
                    else -> filterGroup(channels, favs, g)
                }
            }
            GroupCheckDialog(
                vm, g, toCheck,
                onBeforeStart = {
                    runCatching { ctrl.previewPlayer?.stop() }
                    ctrl.previewKey = null
                },
                onDismiss = {
                    checking = false
                    ctrl.groupActionsFor = null
                    ctrl.previewNonce++ // bring the preview back if the check stopped it
                    refocusGroups++
                },
            )
        } else {
            LiveOptionsDialog(
                groupTitle = groupTitle(g),
                groupCount = counts[g] ?: 0,
                byCountry = if (sortingCountries || !countriesFound) null else byCountry,
                onGroupMode = { country ->
                    Graph.store.updateSettings { it.copy(liveGroupMode = if (country) "country" else "type") }
                    ctrl.selectGroup(GROUP_ALL, enterList = false)
                },
                onCheckGroup = { checking = true },
                onDismiss = {
                    ctrl.groupActionsFor = null
                    refocusGroups++
                },
            )
        }
    }
}

/** The live channels behind [keys], in that order (keys of movies, or of channels the profile may not see, drop out). */
private fun liveItems(keys: Collection<String>, catalog: Catalog, p: Profile?): List<CatalogItem> {
    if (keys.isEmpty()) return emptyList()
    val lib = Graph.library
    return keys.mapNotNull { k -> catalog.byKey[k]?.takeIf { it.kind == Kind.LIVE && lib.allowed(it, p) } }
}

/** Moves a favourite channel up/down/to the top among the favourite channels (favourite movies keep their places). */
private fun moveFavorite(profileId: String, key: String, dir: Int, liveFavs: List<CatalogItem>) {
    val peers = HashSet<String>(liveFavs.size * 2)
    liveFavs.forEach { peers += it.key }
    Graph.store.updateProfile(profileId) { d ->
        d.copy(favorites = LinkedHashSet(GroupOrder.moved(d.favorites.toList(), key, dir) { it in peers }))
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

/**
 * Left pane: Favorites, Recent, All, then the countries. A country (and "Sports" inside it) opens with OK:
 * its sections appear underneath, indented, and the country scrolls to the top of the pane so what it holds
 * is in view. Focus stays on the row that was pressed; rows have stable keys, so nothing jumps when rows
 * come and go. Right (or OK on a row that doesn't open) goes into that group's channels. The switches
 * (order, by country / by type…) live behind Menu, hold OK, or the "Options" row at the bottom.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun GroupsPane(
    ctrl: LiveController,
    groups: List<String>,
    counts: Map<String, Int>,
    selected: String,
    modifier: Modifier,
    status: String?,
    refocus: Int,
    onEnterGroup: (String) -> Unit,
    onOptions: () -> Unit,
    onSearch: () -> Unit,
) {
    val registry = remember { FocusRegistry() }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (groups.indexOf(selected) - 3).coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    // Key of the row under the focus in this pane (a group, or the Options row). Plain holder:
    // only the key handler and the focus helpers read it.
    val focusedRow = remember { arrayOfNulls<String>(1) }
    val latestGroups = rememberUpdatedState(groups)
    val latestSelected = rememberUpdatedState(selected)

    /** Scrolls [key] into view if needed and gives it the focus (a row may need a frame or two to exist). */
    suspend fun focusGroupRow(key: String) {
        val index = latestGroups.value.indexOf(key)
        if (index < 0) return
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) listState.scrollToItem((index - 2).coerceAtLeast(0))
        repeat(10) {
            registry[key]?.let { r -> runCatching { r.requestFocus() } }
            withFrameNanos { }
            if (focusedRow[0] == key) return
        }
    }

    // The options dialog can rebuild the whole list (by country ↔ by type): afterwards the focus goes
    // back to the selected group instead of being left on a row that no longer exists.
    LaunchedEffect(refocus) {
        if (refocus > 0) focusGroupRow(latestSelected.value)
    }

    // A country (or its Sports) was just opened: bring the country to the top of the pane, so the
    // sections that appeared under it are in view. Nothing moves when one is closed.
    val expandedNow = ctrl.expandedCountry
    val sportsNow = ctrl.openSection
    val lastOpen = remember { arrayOf<Any?>(expandedNow, sportsNow) }
    LaunchedEffect(expandedNow, sportsNow) {
        val opened = (expandedNow != null && expandedNow != lastOpen[0]) || (sportsNow != null && sportsNow != lastOpen[1])
        lastOpen[0] = expandedNow
        lastOpen[1] = sportsNow
        if (!opened || expandedNow == null) return@LaunchedEffect
        val index = latestGroups.value.indexOf(countryGroup(expandedNow))
        if (index >= 0) runCatching { listState.animateScrollToItem(index) }
    }

    Column(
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
                // (Right on the group already showing just moves the focus into its list.)
                if (e.key == Key.DirectionRight && fg != null && fg != ctrl.group) {
                    onEnterGroup(fg)
                    return@onPreviewKeyEvent true
                }
                // Wrap-around: Up on the first group jumps to Options at the bottom, Down on Options to the
                // first group. A fresh press only; holding the key stops at the end.
                val up = e.key == Key.DirectionUp
                val down = e.key == Key.DirectionDown
                if ((!up && !down) || groups.isEmpty()) return@onPreviewKeyEvent false
                val cur = focusedRow[0] ?: return@onPreviewKeyEvent false
                val atTop = up && cur == groups.first()
                val atBottom = down && cur == OPTIONS_ROW_KEY
                if (!atTop && !atBottom) return@onPreviewKeyEvent false
                if (e.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                if (atTop) registry[OPTIONS_ROW_KEY]?.let { r -> runCatching { r.requestFocus() } }
                else scope.launch { focusGroupRow(latestGroups.value.first()) }
                true
            }
            // Entering the pane lands on the selected group, not on whatever row is nearest.
            .focusProperties { enter = { registry[ctrl.group] ?: FocusRequester.Default } }
            .focusGroup(),
    ) {
        if (status != null) {
            Text(
                status, Modifier.padding(start = 12.dp, end = 8.dp, top = 10.dp), fontSize = 11.sp,
                color = GoldTokens.TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        ) {
            items(groups, key = { it }, contentType = { 0 }) { g ->
                val country = isCountryGroup(g)
                val sports = hasThirdLevel(ctrl.channels, g)
                GroupRow(
                    group = g,
                    label = groupTitle(g),
                    count = counts[g] ?: 0,
                    selected = g == selected,
                    registry = registry,
                    onFocused = { ctrl.focusedGroup = it; focusedRow[0] = it },
                    onClick = {
                        when {
                            isCountryGroup(it) -> ctrl.toggleCountry(it)
                            hasThirdLevel(ctrl.channels, it) -> ctrl.toggleSports(it)
                            else -> onEnterGroup(it)
                        }
                    },
                    onLongClick = { ctrl.groupActionsFor = it },
                    level = groupLevel(g),
                    expandable = country || sports,
                    expanded = (country && countryOf(g) == expandedNow) || (sports && sportsNow == sectionOf(g)),
                )
            }
        }
        GroupActionRow(
            "🔍  Search", SEARCH_ROW_KEY, registry,
            onFocused = { ctrl.focusedGroup = null; focusedRow[0] = SEARCH_ROW_KEY },
            onClick = onSearch,
            modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 4.dp),
        )
        GroupActionRow(
            "☰  Options", OPTIONS_ROW_KEY, registry,
            onFocused = { ctrl.focusedGroup = null; focusedRow[0] = OPTIONS_ROW_KEY },
            onClick = onOptions,
            modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp),
        )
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
    okFullScreen: Boolean = false,
    emptyText: String = "No channels here",
    onToggleHidden: () -> Unit = {},
) {
    val registry = remember { FocusRegistry() }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                groupTitle(group), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium,
                color = GoldTokens.TextHi, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text("  ${shown.size}", fontSize = 13.sp, color = GoldTokens.TextFaint, style = TabularNumbers)
        }
        // Nothing useful is hidden behind a long press without saying so.
        Text(
            when {
                group == GROUP_FAVORITES -> "OK = watch  ·  Hold OK = move, remove, record"
                okFullScreen -> "OK = watch  ·  Hold OK = favourite, record  ·  0–9 = number"
                else -> "OK = preview, OK again = full screen  ·  Hold OK = options"
            },
            Modifier.padding(start = 6.dp, bottom = 8.dp), fontSize = 11.sp, color = GoldTokens.TextFaint, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (shown.isEmpty() && offlineInGroup == 0) {
            Centered(emptyText)
        } else {
            LazyColumn(
                Modifier.fillMaxSize()
                    .background(GoldTokens.Panel.copy(alpha = 0.55f), GoldTokens.ShapeM)
                    .onFocusChanged {
                        if (it.hasFocus) ctrl.pane = Pane.CHANNELS
                        else if (ctrl.pane == Pane.CHANNELS) ctrl.pane = Pane.NONE
                    }
                    .onPreviewKeyEvent { e ->
                        // Play/Pause on a channel: straight to full screen, whatever OK is set to do.
                        if (e.key == Key.MediaPlayPause || e.key == Key.MediaPlay) {
                            if (e.type == KeyEventType.KeyUp) {
                                ctrl.focused?.takeIf { it.key == ctrl.rowFocusKey }?.let { ctrl.play(it) }
                            }
                            true
                        } else {
                            // Up on the first channel → last, Down on the last row → first (Left/Right untouched).
                            ctrl.wrapChannels(e, shown, offlineInGroup > 0)
                        }
                    }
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
                        onClick = { if (okFullScreen) ctrl.play(it) else ctrl.choose(it) },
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

/**
 * Channel options (hold OK or Menu on a channel). [onMove] is given in Favorites: the channel can be
 * moved up, down or to the top without closing the dialog; [position] says where it is now.
 */
@Composable
fun ChannelActions(
    vm: AppViewModel,
    ch: CatalogItem,
    onDismiss: () -> Unit,
    onWatch: (() -> Unit)? = null,
    onMove: ((dir: Int) -> Unit)? = null,
    position: String? = null,
) {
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
            TvButton(if (isFav) "✕  Remove from favorites" else "♥  Add to favorites", once {
                vm.toggleFavorite(ch.key)
                vm.say(if (isFav) "Removed from favorites" else "Added to favorites")
                onDismiss()
            })
            if (onMove != null) {
                // Stays open, so the channel can be moved several places in one go.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TvButton("▲  Move up", { onMove(-1) })
                    TvButton("▼  Move down", { onMove(1) })
                    TvButton("To top", { onMove(GroupOrder.TO_TOP) })
                }
                if (position != null) Text(position, color = GoldTokens.TextFaint, fontSize = 12.sp)
            }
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
    val state by Graph.store.state.collectAsState()
    val favs = p?.let { state.profileData[it.id]?.favorites }.orEmpty()
    val anyFavInGuide = remember(favs, guide) { favs.any { guide.containsKey(it) } }
    // Opens on your favourites when you have some (a handful of rows instead of thousands).
    var group by remember { mutableStateOf(if (anyFavInGuide) GUIDE_FAVORITES else "All") }
    val focused = remember { mutableStateOf<Pair<CatalogItem, Programme>?>(null) }
    var programmeAsk by remember { mutableStateOf<Pair<CatalogItem, Programme>?>(null) }

    // Filtering and ordering thousands of channels is kept off the main thread; null = not worked out yet.
    val channelsOrNull by produceState<List<CatalogItem>?>(null, catalog, guide, p, group, favs) {
        val g = group
        value = withContext(Dispatchers.Default) {
            lib.live(p).filter {
                guide.containsKey(it.key) && when (g) {
                    "All" -> true
                    GUIDE_FAVORITES -> it.key in favs
                    else -> it.genres.firstOrNull() == g
                }
            }
                // English-language channels first (Canada, US, UK… before Arabic, French…); the playlist's own
                // order inside each half (sortedBy is stable).
                .sortedBy { if (lib.isEnglish(it)) 0 else 1 }
        }
    }
    val channels = channelsOrNull ?: emptyList()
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
            item { Chip("🔍 Search", false, { vm.tab = Tab.SEARCH }) }
            item { Chip("◀ Earlier", false, { start -= 3_600_000L }) }
            item { Chip("Now", false, { start = now - now % 1_800_000L }) }
            item { Chip("Later ▶", false, { start += 3_600_000L }) }
            if (anyFavInGuide) item { Chip("♥ Favorites", group == GUIDE_FAVORITES, { group = GUIDE_FAVORITES }) }
            items(listOf("All") + GenreClassifier.LIVE_GROUPS) { g -> Chip(g, group == g, { group = g }) }
        }
        // Time ruler
        Row(Modifier.padding(start = 24.dp + 150.dp)) {
            for (i in 0 until WINDOW_MIN / 30) {
                Text(hm(start + i * 1_800_000L), Modifier.width(MIN_WIDTH * 30), color = GoldTokens.TextDim, fontSize = 12.sp, style = TabularNumbers)
            }
        }
        if (channelsOrNull == null) {
            Centered("Loading the guide…")
        } else if (channels.isEmpty()) {
            Centered("No channels with guide information in \"${if (group == GUIDE_FAVORITES) "Favorites" else group}\".\nPick another group above.")
        } else LazyColumn(contentPadding = PaddingValues(start = 24.dp, bottom = 40.dp)) {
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
                            else -> programmeAsk = ch to pr // not on yet: remind me / record
                        }
                    },
                )
            }
        }
    }

    programmeAsk?.let { (ch, pr) ->
        ProgrammeDialog(vm, ch, pr, onDismiss = { programmeAsk = null })
    }
}

/** Chip / group name of the favourites filter in the guide (can't clash with a genre). */
private const val GUIDE_FAVORITES = "\u0000favorites"

/** Details of the focused programme. Its own scope, so moving through the grid doesn't recompose the grid. */
@Composable
private fun GuideInfo(focused: MutableState<Pair<CatalogItem, Programme>?>) {
    Column(Modifier.padding(horizontal = 24.dp).height(92.dp)) {
        focused.value?.let { (ch, pr) ->
            Text(pr.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${ch.title} · ${hm(pr.start)}–${hm(pr.stop)}", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                val now = System.currentTimeMillis()
                if (pr.start > now) {
                    Text("   OK = remind me or record", color = GoldTokens.TextFaint, fontSize = 13.sp)
                } else if (pr.stop > now) {
                    Text("   OK = watch", color = GoldTokens.TextFaint, fontSize = 13.sp)
                }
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
        val reminders = state.settings.reminders
        if (recs.isEmpty() && reminders.isEmpty()) {
            Centered("No recordings yet.\nIn the TV Guide, press OK on a programme that hasn't started to record it or be reminded.")
        } else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Reminders set from the guide ("Remind me when it starts"), soonest first.
            if (reminders.isNotEmpty()) {
                item(key = "\u0000reminders-title") {
                    Text("Reminders", style = MaterialTheme.typography.titleMedium, color = GoldTokens.TextHi)
                }
                items(reminders, key = { "rem:${it.channelKey}:${it.start}" }) { r ->
                    Row(
                        Modifier.fillMaxWidth().background(GoldTokens.Raised.copy(alpha = 0.85f), GoldTokens.ShapeM)
                            .border(1.dp, GoldTokens.Line, GoldTokens.ShapeM).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(r.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                            Text("${r.channelTitle} · ${df.format(Date(r.start))}", color = GoldTokens.TextDim, fontSize = 13.sp, maxLines = 1)
                        }
                        TvButton("Remove", { Reminders.remove(r) })
                    }
                }
                if (recs.isNotEmpty()) item(key = "\u0000recordings-title") {
                    Text("Recordings", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, color = GoldTokens.TextHi)
                }
            }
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
