package app.reelbox.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.Graph
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.FastText
import app.reelbox.tv.data.GenreClassifier
import app.reelbox.tv.data.Kind
import app.reelbox.tv.data.Library
import app.reelbox.tv.data.LoadState
import app.reelbox.tv.data.PersonRef
import app.reelbox.tv.data.Services
import app.reelbox.tv.data.TitleSort
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.GoldTokens
import app.reelbox.tv.ui.LocalAppearance
import app.reelbox.tv.ui.TabularNumbers
import app.reelbox.tv.ui.Screen
import app.reelbox.tv.ui.Tab
import app.reelbox.tv.ui.components.Backdrop
import app.reelbox.tv.ui.components.Centered
import app.reelbox.tv.ui.components.Chip
import app.reelbox.tv.ui.components.Focusable
import app.reelbox.tv.ui.components.ItemRow
import app.reelbox.tv.ui.components.PosterCard
import app.reelbox.tv.ui.components.ReminderHost
import app.reelbox.tv.ui.components.SectionTitle
import app.reelbox.tv.ui.components.TvButton
import app.reelbox.tv.ui.components.VSpace
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Composable
fun MainScreen(vm: AppViewModel) {
    val load by Graph.catalog.state.collectAsState()
    val catalog by Graph.catalog.catalog.collectAsState()
    // "Remind me" pop-ups from the TV guide (the player shows them too).
    ReminderHost(vm)
    Row(Modifier.fillMaxSize()) {
        NavRail(vm)
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (catalog.isEmpty && vm.tab != Tab.SETTINGS) {
                when (val l = load) {
                    is LoadState.Loading -> Centered(l.step)
                    is LoadState.Failed -> Centered("Couldn't load playlist:\n${l.message}\n\nCheck it under Settings → Playlists, then press Refresh there.")
                    else -> Centered("Loading your playlist…")
                }
            } else when (vm.tab) {
                Tab.HOME -> HomeTab(vm)
                Tab.SEARCH -> SearchTab(vm)
                Tab.MOVIES -> BrowseTab(vm, Kind.MOVIE)
                Tab.SERIES -> BrowseTab(vm, Kind.SERIES)
                Tab.LIVE -> LiveTab(vm)
                Tab.GUIDE -> GuideTab(vm)
                Tab.RECORDINGS -> RecordingsTab(vm)
                Tab.SETTINGS -> SettingsTab(vm)
            }
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun NavRail(vm: AppViewModel) {
    val accent = MaterialTheme.colorScheme.primary
    val initial = remember { FocusRequester() }
    // In Live TV the menu folds down to a slim strip while you are in the channels (more room for them),
    // and opens again when you move left onto it.
    var railFocused by remember { mutableStateOf(true) }
    val slim = vm.tab == Tab.LIVE && !railFocused
    Column(
        Modifier.width(if (slim) 46.dp else 148.dp).fillMaxHeight()
            .onFocusChanged { railFocused = it.hasFocus }
            // Coming back to the menu always lands on the tab you are in (not on whichever item is nearest).
            .focusProperties { enter = { initial } }
            .focusGroup()
            .background(GoldTokens.Panel.copy(alpha = 0.92f))
            // Hairline on the right edge, TiviMate-style, instead of a hard colour change.
            .drawBehind { drawRect(GoldTokens.Line, topLeft = Offset(size.width - 1.dp.toPx(), 0f), size = Size(1.dp.toPx(), size.height)) }
            .padding(top = 16.dp, bottom = 14.dp, start = 10.dp, end = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // Wordmark: a small "G" mark + name, always brand gold whatever accent is picked.
        Row(Modifier.padding(start = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(20.dp).background(GoldTokens.goldBrush, RoundedCornerShape(5.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text("G", color = GoldTokens.Ink, fontSize = 13.sp, fontWeight = FontWeight.Black)
            }
            if (!slim) Text(
                "GoldTv", Modifier.padding(start = 7.dp),
                style = MaterialTheme.typography.titleSmall.copy(
                    brush = GoldTokens.goldBrush, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.3).sp,
                ),
                maxLines = 1,
            )
        }
        val p = vm.profile
        Focusable(onClick = { vm.reset(Screen.Profiles) }, modifier = Modifier.fillMaxWidth(), shape = GoldTokens.ShapeS, focusScale = 1.03f) { focused ->
            Row(
                Modifier.fillMaxWidth().background(if (focused) GoldTokens.focusFill(accent) else Color.Transparent).padding(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                app.reelbox.tv.ui.components.ProfileAvatar(p, size = 24.dp, corner = 6.dp, letterSize = 12.sp)
                if (!slim) Text(
                    p?.name ?: "", Modifier.padding(start = 8.dp), color = if (focused) GoldTokens.TextHi else GoldTokens.TextDim,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        VSpace(6.dp)
        // The TV guide is part of Live TV now (what's on now and coming up shows for every channel).
        Tab.entries.filter { it != Tab.GUIDE }.forEach { t ->
            val selected = vm.tab == t
            Focusable(
                onClick = { vm.tab = t },
                modifier = Modifier.fillMaxWidth().then(if (selected) Modifier.focusRequester(initial) else Modifier),
                shape = GoldTokens.ShapeS,
                focusScale = 1.03f,
            ) { focused ->
                Row(
                    Modifier.fillMaxWidth()
                        .background(
                            when {
                                focused -> GoldTokens.focusFill(accent)
                                selected -> Color.White.copy(alpha = 0.05f)
                                else -> Color.Transparent
                            },
                        )
                        .padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Selected tab: a short accent bar on the left.
                    Box(
                        Modifier.padding(start = 4.dp).width(3.dp).height(16.dp)
                            .background(if (selected) accent else Color.Transparent, RoundedCornerShape(2.dp)),
                    )
                    Text(
                        if (slim) t.label.take(1) else t.label, Modifier.padding(start = if (slim) 5.dp else 9.dp),
                        color = if (focused || selected) GoldTokens.TextHi else GoldTokens.TextDim,
                        fontWeight = if (focused || selected) FontWeight.SemiBold else FontWeight.Normal,
                        style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                    )
                }
            }
        }
        if (!slim) app.reelbox.tv.ui.components.VpnBadge(Modifier.padding(start = 6.dp, top = 10.dp))
        LaunchedEffect(Unit) { runCatching { initial.requestFocus() } }
    }
}

// ============================ HOME ============================

private val HOME_GENRES = listOf("Action", "Comedy", "Anime", "Sci-Fi", "Thriller", "Horror", "Drama", "Crime", "Animation", "Documentary", "Romance", "Family")

/**
 * The rows built last time, per screen and profile. Working out the rows of a big library takes a Fire TV
 * Stick many seconds; with this, coming back to Home / Movies / Series shows the last rows at once while
 * fresh ones are worked out in the background.
 */
private val rowCache = java.util.concurrent.ConcurrentHashMap<String, List<Library.Row>>()

/**
 * A few rows that are cheap to work out (only the newest few hundred titles are looked at), shown at once
 * while the full set of rows is being built. With 100,000+ titles the full build can take a Fire TV Stick
 * a minute or more the first time; the screen must never sit empty for that long.
 */
private fun quickRows(vm: AppViewModel, kind: Kind?): List<Library.Row> {
    val lib = Graph.library
    val p = vm.profile ?: return emptyList()
    val c = Graph.catalog.catalog.value
    fun newest(all: List<CatalogItem>) =
        all.sortedByDescending { it.added }.asSequence().take(600).filter { lib.allowed(it, p) && lib.recommendable(it) }.take(30).toList()
    val rows = ArrayList<Library.Row>()
    rows += Library.Row("Continue watching", lib.continueWatching(p.id).filter { kind == null || it.kind == kind })
    if (kind == null || kind == Kind.MOVIE) rows += Library.Row("Recently added movies", newest(c.movies))
    if (kind == null || kind == Kind.SERIES) rows += Library.Row("Recently added series", newest(c.series))
    return rows.filter { it.items.size >= 3 || it.title == "Continue watching" && it.items.isNotEmpty() }
}

@Composable
fun HomeTab(vm: AppViewModel) {
    val lib = Graph.library
    val p = vm.profile
    val catalog by Graph.catalog.catalog.collectAsState()
    val state by Graph.store.state.collectAsState()
    val pdata = p?.let { state.profileData[it.id] }
    val cacheKey = "home|${p?.id}"
    var hero by remember { mutableStateOf(rowCache[cacheKey]?.firstOrNull()?.items?.firstOrNull()) }

    val rows by produceState(rowCache[cacheKey] ?: emptyList(), catalog, p, vm.trending, pdata) {
        if (value.isEmpty()) {
            value = withContext(Dispatchers.Default) { quickRows(vm, null) }
            if (hero == null) hero = value.firstOrNull()?.items?.firstOrNull()
        }
        while (true) {
            val built = withContext(Dispatchers.Default) { buildHomeRows(vm) }
            if (built.isNotEmpty() || value.isEmpty()) value = built
            if (value.isNotEmpty()) rowCache[cacheKey] = value
            if (hero == null) hero = value.firstOrNull()?.items?.firstOrNull()
            delay(120_000) // refresh as metadata enriches in the background
        }
    }

    Box(Modifier.fillMaxSize()) {
        Graph.meta.version.collectAsState().value
        Backdrop(hero?.let { lib.backdrop(it) })
        Column(Modifier.fillMaxSize()) {
            Hero(hero, Modifier.height(HERO_HEIGHT).fillMaxWidth())
            if (rows.isEmpty()) Centered("Building your home screen…")
            else CompactRows(vm, rows, onFocused = { hero = it }, modifier = Modifier.weight(1f))
        }
    }
}

private fun buildHomeRows(vm: AppViewModel): List<Library.Row> {
    val lib = Graph.library
    val p = vm.profile ?: return emptyList()
    val allMovies = lib.movies(p)
    val allSeries = lib.series(p)
    // Recommendations: English-language titles plus internationally acclaimed ones (see Library.recommendable).
    val movies = allMovies.filter { lib.recommendable(it) }
    val series = allSeries.filter { lib.recommendable(it) }
    val rows = ArrayList<Library.Row>()
    rows += Library.Row("Continue watching", lib.continueWatching(p.id))
    val trending = lib.itemsForCredits(vm.trending, p).filter { lib.recommendable(it) }.take(10)
    rows += if (trending.size >= 5) Library.Row("Top 10 today", trending, numbered = true)
    else Library.Row("Top 10 new releases", lib.topRated(lib.recentlyAdded(movies + series, 150), 10), numbered = true)
    lib.becauseYouWatched(p.id, p)?.let { rows += it }
    rows += Library.Row("My list", lib.favorites(p.id).filter { lib.allowed(it, p) })
    rows += Library.Row("Recently added movies", lib.recentlyAdded(movies))
    rows += Library.Row("Recently added series", lib.recentlyAdded(series))
    rows += Library.Row("Top rated movies", lib.topRated(movies))
    rows += Library.Row("Top rated series", lib.topRated(series))
    for (g in HOME_GENRES) {
        val items = lib.byGenre(movies + series, g)
        if (items.size >= 4) rows += Library.Row(g, lib.topRated(items, 30).ifEmpty { items.take(30) })
    }
    // Acclaimed films in other languages, kept together near the bottom.
    val world = (allMovies + allSeries).filter { lib.acclaimed(it) && !lib.isEnglish(it) }
    rows += Library.Row("World cinema", world.sortedByDescending { lib.quality(it) }.take(30))
    return rows.filter { it.items.isNotEmpty() }
}

/** Height of the title area on Home / Movies / Series: small, so three rows fit below it. */
private val HERO_HEIGHT = 148.dp

/** Title area at the top-left, over the backdrop, following whatever is focused. */
@Composable
fun Hero(item: CatalogItem?, modifier: Modifier = Modifier) {
    val lib = Graph.library
    Column(modifier.padding(start = app.reelbox.tv.ui.components.CompactGutter + 2.dp, top = 16.dp, end = 220.dp)) {
        if (item == null) return@Column
        val m = Graph.meta.get(item.key)
        if (m?.logo != null) {
            AsyncImage(model = m.logo, contentDescription = item.title, modifier = Modifier.heightIn(max = 46.dp).width(240.dp), contentScale = ContentScale.Fit, alignment = Alignment.CenterStart)
        } else {
            Text(
                item.title, fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.ExtraBold,
                color = GoldTokens.TextHi, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        VSpace(6.dp)
        MetaLine(item, fontSize = 13.sp)
        VSpace(6.dp)
        Text(
            lib.plot(item) ?: "", Modifier.widthIn(max = 540.dp), color = GoldTokens.TextHi.copy(alpha = 0.78f),
            maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, lineHeight = 18.sp,
        )
    }
}

/** "2021 · Sci-Fi, Drama · 2h 35m · IMDb 8.0 · RT 83% · TMDB 7.8 · 4K" */
@Composable
fun MetaLine(item: CatalogItem, fontSize: TextUnit = TextUnit.Unspecified) {
    val lib = Graph.library
    val m = Graph.meta.get(item.key)
    val metaColor = GoldTokens.TextHi.copy(alpha = 0.82f)
    Row(horizontalArrangement = Arrangement.spacedBy(if (fontSize == TextUnit.Unspecified) 12.dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
        lib.year(item)?.let { Text("$it", color = metaColor, fontSize = fontSize) }
        val g = lib.genres(item).take(3)
        if (g.isNotEmpty()) Text(g.take(2).joinToString(", "), color = metaColor, maxLines = 1, fontSize = fontSize)
        m?.runtimeMin?.takeIf { it > 0 }?.let { Text(if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m", color = metaColor, fontSize = fontSize) }
        m?.seasons?.let { Text(if (it == 1) "1 season" else "$it seasons", color = metaColor, fontSize = fontSize) }
        m?.imdb?.let { RatingPill("IMDb", "%.1f".format(it), Color(0xFFF5C518), Color.Black) }
        m?.rottenTomatoes?.let { RatingPill("RT", "$it%", if (it >= 60) Color(0xFFFA320A) else Color(0xFF6AB04C), Color.White) }
        m?.tmdb?.let { RatingPill("TMDB", "%.1f".format(it), Color(0xFF01B4E4), Color.Black) }
        if (m?.imdb == null && m?.tmdb == null) item.providerRating?.let { RatingPill("★", "%.1f".format(if (it > 10) it / 10 else it), Color.White.copy(alpha = 0.2f), Color.White) }
        app.reelbox.tv.ui.components.QualityBadge(item.bestQuality)
    }
}

@Composable
fun RatingPill(label: String, value: String, bg: Color, fg: Color) {
    Row(Modifier.background(bg, RoundedCornerShape(5.dp)).padding(horizontal = 7.dp, vertical = 2.dp)) {
        Text(label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Black)
        Text(" $value", color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Netflix-style stack of compact rows. The row that has focus is kept in the middle of the list,
 * so the row above and the row below always peek in (about three rows on screen).
 */
@Composable
private fun CompactRows(
    vm: AppViewModel,
    rows: List<Library.Row>,
    onFocused: (CatalogItem) -> Unit,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
) {
    val p = vm.profile
    val listState = rememberLazyListState()
    var focusedIndex by remember { mutableStateOf(-1) }
    KeepFocusedRowCentred(listState, focusedIndex)
    val offset = if (header != null) 1 else 0
    LazyColumn(modifier.fillMaxWidth(), state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
        if (header != null) {
            item(key = "header") {
                Box(Modifier.onFocusChanged { if (it.hasFocus) focusedIndex = 0 }) { header() }
            }
        }
        itemsIndexed(rows, key = { _, r -> r.title }) { i, row ->
            Box(Modifier.onFocusChanged { if (it.hasFocus) focusedIndex = i + offset }) {
                ItemRow(
                    row,
                    onClick = { vm.open(it) },
                    onFocused = onFocused,
                    onLongClick = { vm.toggleFavorite(it.key); vm.say(if (vm.isFavorite(it.key)) "Added to My list" else "Removed from My list") },
                    progress = { item -> p?.let { pr -> Graph.store.data(pr.id).history[item.key]?.fraction } },
                    compact = true,
                )
            }
        }
    }
}

/** Scrolls the list so the item at [focusedIndex] sits a little above the middle of the viewport. */
@Composable
private fun KeepFocusedRowCentred(state: LazyListState, focusedIndex: Int) {
    LaunchedEffect(state, focusedIndex) {
        if (focusedIndex < 0) return@LaunchedEffect
        // Let focus's own bring-into-view start first; this scroll then replaces it.
        withFrameNanos { }
        val info = state.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.index == focusedIndex } ?: return@LaunchedEffect
        val viewport = info.viewportEndOffset - info.viewportStartOffset
        val target = info.viewportStartOffset + ((viewport - row.size) * 0.45f).toInt()
        val delta = (row.offset - target).toFloat()
        if (abs(delta) > 2f) state.animateScrollBy(delta, tween(240, easing = FastOutSlowInEasing))
    }
}

// ============================ BROWSE ============================

private enum class Sort(val label: String) { RATING("Top rated"), ADDED("Recently added"), AZ("A–Z"), YEAR("Newest") }

// ============================ MOVIES / SERIES (Netflix-style) ============================

/**
 * Movies / Series tab: a small hero that follows focus, then compact rows chosen by real ratings
 * (IMDb / Rotten Tomatoes / TMDB) instead of the provider's own order, English first.
 * "All movies" / a genre chip opens a full grid with a genre list on the left.
 */
@Composable
fun BrowseTab(vm: AppViewModel, kind: Kind) {
    var gridGenre by remember(kind) { mutableStateOf<String?>(null) }
    var gridOpen by remember(kind) { mutableStateOf(false) }
    if (gridOpen) {
        BrowseGrid(vm, kind, gridGenre) { gridOpen = false }
        return
    }
    val lib = Graph.library
    val p = vm.profile
    val catalog by Graph.catalog.catalog.collectAsState()
    val state by Graph.store.state.collectAsState()
    val pdata = p?.let { state.profileData[it.id] }
    val cacheKey = "$kind|${p?.id}"
    var hero by remember(kind) { mutableStateOf(rowCache[cacheKey]?.firstOrNull()?.items?.firstOrNull()) }

    val rows by produceState(rowCache[cacheKey] ?: emptyList(), catalog, p, pdata, kind) {
        if (value.isEmpty()) {
            value = withContext(Dispatchers.Default) { quickRows(vm, kind) }
            if (hero == null) hero = value.firstOrNull()?.items?.firstOrNull()
        }
        while (true) {
            val built = withContext(Dispatchers.Default) { buildBrowseRows(vm, kind) }
            if (built.isNotEmpty() || value.isEmpty()) value = built
            if (value.isNotEmpty()) rowCache[cacheKey] = value
            if (hero == null) hero = value.firstOrNull()?.items?.firstOrNull()
            delay(120_000) // ratings arrive in the background; re-rank every couple of minutes
        }
    }
    val genreChips by produceState(emptyList<String>(), catalog, p, kind, rows.size) {
        value = withContext(Dispatchers.Default) {
            val items = if (kind == Kind.MOVIE) lib.movies(p) else lib.series(p)
            val counts = HashMap<String, Int>()
            items.forEach { i -> lib.genres(i).forEach { counts[it] = (counts[it] ?: 0) + 1 } }
            GenreClassifier.MOVIE_GENRES.filter { (counts[it] ?: 0) > 0 }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Graph.meta.version.collectAsState().value
        Backdrop(hero?.let { lib.backdrop(it) })
        Column(Modifier.fillMaxSize()) {
            Hero(hero, Modifier.height(HERO_HEIGHT).fillMaxWidth())
            val noneInPlaylist = (if (kind == Kind.MOVIE) catalog.movies else catalog.series).isEmpty()
            val refreshing by Graph.catalog.refreshing.collectAsState()
            if (rows.isEmpty() && noneInPlaylist) {
                // Say what is really going on instead of a "loading" message that never ends.
                Column(Modifier.fillMaxWidth().padding(top = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val what = if (kind == Kind.MOVIE) "movies" else "series"
                    Text(
                        if (refreshing) "Loading $what from your provider… this can take a few minutes for a big library."
                        else "Your provider sent no $what the last time the playlist was loaded.",
                        color = GoldTokens.TextDim,
                    )
                    VSpace(12.dp)
                    if (!refreshing) TvButton("Load them again", { vm.refresh(true); vm.say("Reloading your playlist…") }, primary = true)
                }
            } else if (rows.isEmpty()) Centered("Picking the good stuff…")
            else CompactRows(
                vm, rows, onFocused = { hero = it }, modifier = Modifier.weight(1f),
                header = {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = app.reelbox.tv.ui.components.CompactGutter, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item { Chip("🔍 Search", false, { vm.tab = Tab.SEARCH }) }
                        item { Chip(if (kind == Kind.MOVIE) "All movies" else "All series", false, { gridGenre = null; gridOpen = true }) }
                        items(genreChips, key = { it }) { g -> Chip(g, false, { gridGenre = g; gridOpen = true }) }
                    }
                },
            )
        }
    }
}

/** Rows for the Movies / Series tab, ranked by [Library.quality], not provider order. */
private fun buildBrowseRows(vm: AppViewModel, kind: Kind): List<Library.Row> {
    val lib = Graph.library
    val p = vm.profile ?: return emptyList()
    val everything = if (kind == Kind.MOVIE) lib.movies(p) else lib.series(p)
    if (everything.isEmpty()) return emptyList()
    // Recommendation rows: English-language titles plus internationally acclaimed ones. The rest stays
    // reachable through "World cinema", the grid ("All languages") and search.
    val pool = everything.filter { lib.recommendable(it) }
    val noun = if (kind == Kind.MOVIE) "movies" else "series"
    val nowYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
    // Rotate the picks once a day so the rows don't show the same 30 titles forever.
    val daySeed = (System.currentTimeMillis() / 86_400_000L)
    fun fresh(items: List<CatalogItem>, n: Int = 30, deep: Int = 90): List<CatalogItem> {
        val top = items.sortedByDescending { lib.quality(it) }.take(deep)
        if (top.size <= n) return top
        val keep = top.take(n / 3) // the very best always stay
        val rest = top.drop(n / 3).shuffled(java.util.Random(daySeed + items.size))
        return keep + rest.take(n - keep.size)
    }
    val rated = pool.filter { lib.wellRated(it) }
    val q = HashMap<String, Double>(rated.size * 2).apply { rated.forEach { put(it.key, lib.quality(it)) } }
    fun qual(i: CatalogItem) = q[i.key] ?: 0.0

    val rows = ArrayList<Library.Row>()
    rows += Library.Row("Continue watching", lib.continueWatching(p.id).filter { it.kind == kind })
    lib.becauseYouWatched(p.id, p)?.let { r ->
        val same = r.items.filter { it.kind == kind }
        if (same.size >= 4) rows += Library.Row(r.title, same)
    }
    // New arrivals, but only the ones that are actually any good.
    val newGood = lib.recentlyAdded(pool, 300).filter { qual(it) >= 6.6 }
    rows += Library.Row("New & worth watching", newGood.sortedByDescending { qual(it) }.take(30))
    // Netflix-style numbered Top 10 from what's trending on TMDB today, if it's in your playlist.
    lib.itemsForCredits(vm.trending, p).filter { it.kind == kind && lib.recommendable(it) }.take(10).takeIf { it.size >= 5 }?.let {
        rows += Library.Row("Top 10 $noun today", it, numbered = true)
    }
    rows += Library.Row("Critically acclaimed", fresh(rated.filter { qual(it) >= 7.7 }))
    // One row per streaming service (Prime Video / Crave style "included with" rows).
    val byService = HashMap<String, MutableList<CatalogItem>>()
    pool.forEach { item -> lib.services(item).forEach { s -> byService.getOrPut(s) { ArrayList() }.add(item) } }
    for (svc in Services.ORDER) {
        val items = byService[svc] ?: continue
        if (items.size < 4) continue
        val ranked = items.sortedWith(compareByDescending<CatalogItem> { qual(it) }.thenByDescending { it.added })
        rows += Library.Row("On $svc", ranked.take(40))
    }
    rows += Library.Row(
        "Hidden gems",
        fresh(rated.filter { qual(it) in 7.0..8.3 && (lib.year(it) ?: nowYear) <= nowYear - 3 }, deep = 200)
            .shuffled(java.util.Random(daySeed)),
    )
    rows += Library.Row("Recent hits", fresh(rated.filter { (lib.year(it) ?: 0) >= nowYear - 3 && qual(it) >= 6.8 }))
    rows += Library.Row("Modern classics", fresh(rated.filter { (lib.year(it) ?: 0) in 2000..(nowYear - 6) && qual(it) >= 7.4 }))
    rows += Library.Row("All-time classics", fresh(rated.filter { (lib.year(it) ?: 9999) < 2000 && qual(it) >= 7.4 }))
    lib.favorites(p.id).filter { it.kind == kind && lib.allowed(it, p) }.takeIf { it.isNotEmpty() }?.let {
        rows += Library.Row("My list", it)
    }
    for (g in GenreClassifier.MOVIE_GENRES) {
        val inGenre = rated.filter { g in lib.genres(it) && qual(it) >= 6.3 }
        if (inGenre.size >= 6) rows += Library.Row("Best of $g", fresh(inGenre))
    }
    // Acclaimed titles in other languages, together near the bottom.
    val world = everything.filter { lib.acclaimed(it) && !lib.isEnglish(it) }
    rows += Library.Row(if (kind == Kind.MOVIE) "World cinema" else "World TV", fresh(world))
    rows += Library.Row("Recently added $noun", lib.recentlyAdded(pool))
    // Before ratings arrive (no TMDB/OMDb key, or first run) fall back to provider data.
    if (rated.size < 20) rows += Library.Row("Top rated $noun", lib.topRated(pool))
    return rows.filter { it.items.size >= 3 || it.title == "Continue watching" && it.items.isNotEmpty() }
}

@Composable
private fun BrowseGrid(vm: AppViewModel, kind: Kind, startGenre: String?, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val lib = Graph.library
    val catalog by Graph.catalog.catalog.collectAsState()
    val metaVersion by Graph.meta.version.collectAsState()
    val p = vm.profile
    var genre by remember(kind) { mutableStateOf(startGenre) }
    var sort by remember(kind) { mutableStateOf(Sort.RATING) }
    // Default: English-language titles plus acclaimed ones in any language; one press shows everything.
    var allLanguages by remember(kind) { mutableStateOf(false) }

    // Filtering, counting and sorting 50k+ titles freezes a Fire TV Stick for a second or more:
    // done on a background thread, the grid fills in when it's ready.
    val pool by produceState(GridPool(emptyList(), emptySet(), false), catalog, p, kind, allLanguages, metaVersion / 200) {
        val everyLanguage = allLanguages
        value = withContext(Dispatchers.Default) {
            val src = if (kind == Kind.MOVIE) lib.movies(p) else lib.series(p)
            // One pass: which titles are English, and which may be listed (English + acclaimed, or everything).
            val english = HashSet<String>(src.size)
            val items = ArrayList<CatalogItem>(src.size)
            for (i in src) {
                val en = lib.isEnglish(i)
                if (en) english += i.key
                if (everyLanguage || en || lib.acclaimed(i)) items += i
            }
            GridPool(items, english, true)
        }
    }
    val all = pool.items
    val genreCounts by produceState(emptyList<Pair<String, Int>>(), all, metaVersion / 200) {
        val src = all
        value = withContext(Dispatchers.Default) {
            val counts = HashMap<String, Int>()
            src.forEach { i -> lib.genres(i).forEach { counts[it] = (counts[it] ?: 0) + 1 } }
            GenreClassifier.MOVIE_GENRES.filter { (counts[it] ?: 0) > 0 }.map { it to counts[it]!! }
        }
    }
    val shown by produceState(emptyList<CatalogItem>(), pool, genre, sort, metaVersion / 200) {
        val src = pool.items
        val english = pool.english
        val g0 = genre
        val s0 = sort
        value = withContext(Dispatchers.Default) {
            val f = g0?.let { g -> src.filter { g in lib.genres(it) } } ?: src
            // English first in every order: titles in other languages (the acclaimed ones, or everything with
            // "All languages" on) follow, in the same order among themselves. "Top rated" stays a pure
            // quality ranking; language only breaks ties there (all the unrated titles, for one).
            fun other(i: CatalogItem) = if (i.key in english) 0 else 1
            when (s0) {
                Sort.RATING -> f.sortedWith(
                    compareByDescending<CatalogItem> { lib.quality(it) }.thenBy { other(it) }.thenByDescending { lib.sortValue(it) },
                )
                Sort.ADDED -> f.sortedWith(compareBy<CatalogItem> { other(it) }.thenByDescending { it.added })
                // A–Z ignores tags and symbols in front of a name ("AR| …", "[AR] …", "4K-AR - …") and a leading
                // "The". Keys are worked out once per title, not once per comparison.
                Sort.AZ -> f.map { Triple(other(it), TitleSort.key(it.title), it) }
                    .sortedWith(compareBy<Triple<Int, String, CatalogItem>>({ it.first }, { it.second }))
                    .map { it.third }
                Sort.YEAR -> f.sortedWith(compareBy<CatalogItem> { other(it) }.thenByDescending { lib.year(it) ?: 0 })
            }
        }
    }

    // Pending genre: follows focus in the left list, applied after a short pause so scrolling
    // through genres with the remote doesn't rebuild the grid on every step.
    var pendingGenre by remember(kind) { mutableStateOf<String?>(null) }
    var pendingSet by remember(kind) { mutableStateOf(false) }
    LaunchedEffect(pendingGenre, pendingSet) {
        if (!pendingSet) return@LaunchedEffect
        delay(350)
        genre = pendingGenre
        pendingSet = false
    }
    var focusedTitle by remember(kind) { mutableStateOf<CatalogItem?>(null) }
    val gridState = rememberLazyGridState()
    LaunchedEffect(genre, sort, allLanguages) { runCatching { gridState.scrollToItem(0) } }

    // The chip that opened this grid is gone, so say where the focus goes: on the genre that was picked
    // ("All" for "All movies"), from where Right goes into the posters and Up reaches sort and language.
    val startFocus = remember { FocusRequester() }
    val leftState = rememberLazyListState()
    var focusPlaced by remember(kind) { mutableStateOf(false) }
    LaunchedEffect(genreCounts.size) {
        if (focusPlaced) return@LaunchedEffect
        if (startGenre != null) {
            val i = genreCounts.indexOfFirst { it.first == startGenre }
            if (i < 0) return@LaunchedEffect // genres not counted yet; this runs again when they are
            runCatching { leftState.scrollToItem((GRID_LIST_FIXED_ROWS + i - 3).coerceAtLeast(0)) }
        }
        repeat(10) {
            withFrameNanos { }
            if (runCatching { startFocus.requestFocus() }.isSuccess) {
                focusPlaced = true
                return@LaunchedEffect
            }
        }
    }

    Row(Modifier.fillMaxSize()) {
        // ---- Left: search, sort and genres (TiviMate-style list) ----
        LazyColumn(
            Modifier.width(176.dp).fillMaxHeight()
                .background(GoldTokens.Panel.copy(alpha = 0.7f))
                .drawBehind { drawRect(GoldTokens.Line, topLeft = Offset(size.width - 1.dp.toPx(), 0f), size = Size(1.dp.toPx(), size.height)) },
            state = leftState,
            contentPadding = PaddingValues(vertical = 20.dp, horizontal = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(key = "title") {
                Text(
                    if (kind == Kind.MOVIE) "Movies" else "Series",
                    Modifier.padding(start = 8.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                )
            }
            item(key = "search") { BrowseListItem("🔍  Search", selected = false, onClick = { vm.tab = Tab.SEARCH }) }
            item(key = "sort") {
                BrowseListItem("⇅  ${sort.label}", selected = false, onClick = {
                    sort = Sort.entries[(sort.ordinal + 1) % Sort.entries.size]
                })
            }
            item(key = "lang") {
                // Off (default): English-language titles plus acclaimed ones. On: everything, English still first.
                BrowseListItem(if (allLanguages) "🌐  All languages: On" else "🌐  All languages: Off", selected = false, onClick = {
                    allLanguages = !allLanguages
                })
            }
            item(key = "gap") { VSpace(8.dp) }
            item(key = "all") {
                BrowseListItem(
                    "All", count = all.size, selected = genre == null,
                    onClick = { genre = null; pendingSet = false },
                    onFocused = { pendingGenre = null; pendingSet = true },
                    modifier = if (startGenre == null) Modifier.focusRequester(startFocus) else Modifier,
                )
            }
            items(genreCounts, key = { "g_" + it.first }) { (g, n) ->
                BrowseListItem(
                    g, count = n, selected = genre == g,
                    onClick = { genre = g; pendingSet = false },
                    onFocused = { pendingGenre = g; pendingSet = true },
                    modifier = if (g == startGenre) Modifier.focusRequester(startFocus) else Modifier,
                )
            }
        }

        // ---- Right: info line + compact poster grid (several rows visible at once) ----
        Column(Modifier.weight(1f).fillMaxHeight().padding(top = 18.dp)) {
            Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(genre ?: "All", style = MaterialTheme.typography.titleLarge, color = GoldTokens.TextHi)
                Text(
                    "  ·  ${shown.size} titles  ·  ${sort.label}  ·  ${if (allLanguages) "all languages, English first" else "English + acclaimed"}",
                    color = GoldTokens.TextFaint, fontSize = 13.sp,
                )
            }
            val f = focusedTitle
            Text(
                if (f != null) listOfNotNull(f.title, lib.year(f)?.toString()).joinToString("  ·  ") else " ",
                Modifier.padding(start = 24.dp, top = 4.dp, end = 24.dp),
                color = GoldTokens.TextDim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!pool.ready) {
                Centered(if (kind == Kind.MOVIE) "Sorting your movies…" else "Sorting your series…")
            } else if (all.isEmpty()) {
                Centered(
                    if (allLanguages) "Nothing here yet.\nCheck the playlist under Settings → Playlists."
                    else "No English-language titles found.\nTurn on \"All languages\" on the left to see everything.",
                )
            } else if (shown.isEmpty()) {
                Centered("Nothing in this genre.\nPick another one on the left.")
            } else {
                val w = 108.dp * LocalAppearance.current.cardScale
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(w + 10.dp),
                    contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(shown, key = { it.key }) { item ->
                        PosterCard(
                            item, onClick = { vm.open(item) }, baseWidth = 108.dp,
                            onFocused = { focusedTitle = item },
                            onLongClick = { vm.toggleFavorite(item.key); vm.say(if (vm.isFavorite(item.key)) "Added to My list" else "Removed from My list") },
                        )
                    }
                }
            }
        }
    }
}

/** Rows above "All" in the grid's left list: title, search, sort, language, gap. */
private const val GRID_LIST_FIXED_ROWS = 5

/** What the Movies/Series grid lists, with the keys of the English-language titles ([ready] = worked out). */
private class GridPool(val items: List<CatalogItem>, val english: Set<String>, val ready: Boolean)

/** One row in the Movies/Series left list: label, optional count, highlighted when selected. */
@Composable
private fun BrowseListItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    count: Int? = null,
    onFocused: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Focusable(onClick, modifier.fillMaxWidth(), onFocused = onFocused, shape = GoldTokens.ShapeS, focusScale = 1.03f) { focused ->
        val accent = MaterialTheme.colorScheme.primary
        val bg = when {
            focused -> GoldTokens.focusFill(accent)
            selected -> Color.White.copy(alpha = 0.05f)
            else -> Color.Transparent
        }
        Row(
            Modifier.fillMaxWidth().background(bg)
                // Selected genre: accent bar on the left edge.
                .drawBehind { if (selected) drawRect(accent, size = Size(3.dp.toPx(), size.height)) }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label, Modifier.weight(1f), color = if (focused || selected) GoldTokens.TextHi else GoldTokens.TextDim,
                fontSize = 14.sp, fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (count != null) {
                Text(
                    count.toString(), color = if (selected) accent else GoldTokens.TextFaint,
                    fontSize = 12.sp, style = TabularNumbers,
                )
            }
        }
    }
}

// ============================ SEARCH ============================

/**
 * One search for everything: live channels, what's on TV (programme titles in the guide), people, and
 * movies & series. English-language results come first in every section; a title that matches the words
 * as typed still comes before loose matches, whatever its language.
 */
@Composable
fun SearchTab(vm: AppViewModel) {
    val lib = Graph.library
    var query by remember { mutableStateOf("") }
    var titles by remember { mutableStateOf<List<CatalogItem>>(emptyList()) }
    var channels by remember { mutableStateOf<List<CatalogItem>>(emptyList()) }
    var people by remember { mutableStateOf<List<PersonRef>>(emptyList()) }
    var programmes by remember { mutableStateOf<List<GuideSearch.Hit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var programmeAsk by remember { mutableStateOf<GuideSearch.Hit?>(null) }
    LaunchedEffect(query) {
        delay(250)
        val q = query
        if (q.isBlank()) {
            titles = emptyList(); channels = emptyList(); people = emptyList(); programmes = emptyList()
            searching = false
            return@LaunchedEffect
        }
        searching = true
        val p = vm.profile
        val found = withContext(Dispatchers.Default) {
            GuideSearch.englishFirst(lib.search(q, p), q, { FastText.simplify(it) }, { it.title }, { lib.isEnglish(it) })
        }
        channels = found.filter { it.kind == Kind.LIVE }.take(40)
        titles = found.filter { it.kind != Kind.LIVE }
        people = withContext(Dispatchers.Default) { lib.searchPeople(q) }
        searching = false
        // Remember what was searched (once typing has stopped and it found something): the last five show as shortcuts.
        if (q.trim().length >= 2 && found.isNotEmpty()) launch {
            delay(2500)
            val t = q.trim()
            Graph.store.updateSettings { st ->
                st.copy(recentSearches = (listOf(t) + st.recentSearches.filterNot { it.equals(t, ignoreCase = true) || t.startsWith(it, ignoreCase = true) }).take(5))
            }
        }
        // Programme titles in the TV guide: on now, or starting within a day.
        programmes = withContext(Dispatchers.Default) {
            GuideSearch.find(
                q, Graph.epg.guide.value, Graph.catalog.catalog.value.byKey, System.currentTimeMillis(),
                allowed = { lib.allowed(it, p) }, isEnglish = { lib.isEnglish(it) },
            )
        }
    }
    Column(Modifier.fillMaxSize().padding(top = 24.dp)) {
        Box(Modifier.padding(horizontal = 40.dp).width(600.dp)) {
            Field("Search movies, series, channels, TV programmes, people… (typos are fine)", query) { query = it }
        }
        PhoneRemoteHint(Modifier.padding(start = 40.dp, top = 2.dp))
        val recentSearches = Graph.store.state.collectAsState().value.settings.recentSearches
        if (recentSearches.isNotEmpty()) {
            LazyRow(contentPadding = PaddingValues(horizontal = 40.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(recentSearches, key = { it }) { r -> Chip("↺ $r", r.equals(query.trim(), ignoreCase = true), { query = r }) }
            }
        }
        val nothing = titles.isEmpty() && channels.isEmpty() && people.isEmpty() && programmes.isEmpty()
        when {
            query.isBlank() -> Centered(
                "Press OK on the box above and type a title, a channel, a programme or a person.",
                Modifier.height(160.dp),
            )
            nothing && searching -> Centered("Searching…", Modifier.height(160.dp))
            nothing -> Centered("Nothing found for \"$query\".\nCheck the spelling, or try fewer words.", Modifier.height(160.dp))
        }
        val now = remember(programmes) { System.currentTimeMillis() }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp * LocalAppearance.current.cardScale),
            contentPadding = PaddingValues(horizontal = 40.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (channels.isNotEmpty()) {
                item(key = "\u0000channels", span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        SectionTitle("Channels  ·  OK = watch", Modifier.padding(top = 0.dp))
                        LazyRow(contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(channels, key = { it.key }) { ch -> PosterCard(ch, onClick = { vm.open(ch) }, baseWidth = 100.dp) }
                        }
                    }
                }
            }
            if (programmes.isNotEmpty()) {
                item(key = "\u0000programmes", span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        SectionTitle("On TV  ·  now and coming up")
                        LazyRow(contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            itemsIndexed(programmes, key = { _, h -> "${h.channel.key}@${h.programme.start}" }) { _, h ->
                                ProgrammeCard(h, now) {
                                    if (h.programme.start <= System.currentTimeMillis()) vm.playLive(h.channel) else programmeAsk = h
                                }
                            }
                        }
                    }
                }
            }
            if (people.isNotEmpty()) {
                item(key = "\u0000people", span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        SectionTitle("People")
                        LazyRow(contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(people, key = { it.name }) { person -> PersonCard(person) { vm.push(Screen.Person(person.id, person.name)) } }
                        }
                    }
                }
            }
            if (titles.isNotEmpty()) {
                item(key = "\u0000titles", span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Movies & series") }
                items(titles, key = { it.key }) { item -> PosterCard(item, onClick = { vm.open(item) }) }
            }
        }
    }
    programmeAsk?.let { h ->
        ProgrammeDialog(vm, h.channel, h.programme, onDismiss = { programmeAsk = null })
    }
}

/** A programme found in the guide: title, channel, and when it is on. */
@Composable
private fun ProgrammeCard(hit: GuideSearch.Hit, now: Long, onClick: () -> Unit) {
    val pr = hit.programme
    val time = remember { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT) }
    val day = remember { java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT) }
    val onNow = pr.start <= now
    val whenText = when {
        onNow -> "On now · until ${time.format(java.util.Date(pr.stop))}"
        day.format(java.util.Date(pr.start)) == day.format(java.util.Date(now)) -> "Today ${time.format(java.util.Date(pr.start))}"
        else -> "Tomorrow ${time.format(java.util.Date(pr.start))}"
    }
    Focusable(onClick, Modifier.width(230.dp), focusScale = 1.03f) { focused ->
        val accent = MaterialTheme.colorScheme.primary
        Column(
            Modifier.fillMaxWidth().background(if (focused) GoldTokens.focusFill(accent) else GoldTokens.Raised).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(pr.title, color = GoldTokens.TextHi, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(hit.channel.title, color = GoldTokens.TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(whenText, color = if (onNow) accent else GoldTokens.TextFaint, fontSize = 12.sp, maxLines = 1, style = TabularNumbers)
        }
    }
}

@Composable
fun PersonCard(person: PersonRef, onClick: () -> Unit) {
    Column(Modifier.width(110.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Focusable(onClick, Modifier.size(96.dp), shape = RoundedCornerShape(50)) {
            Box(Modifier.fillMaxSize().background(GoldTokens.Raised), contentAlignment = Alignment.Center) {
                if (person.photo != null) AsyncImage(model = person.photo, contentDescription = person.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Text(person.name.split(' ').mapNotNull { it.firstOrNull() }.take(2).joinToString(""), fontSize = 28.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text(person.name, Modifier.padding(top = 6.dp), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        person.role?.let { Text(it, fontSize = 11.sp, color = GoldTokens.TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}
