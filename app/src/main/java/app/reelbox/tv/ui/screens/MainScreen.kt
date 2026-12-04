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
import app.reelbox.tv.data.GenreClassifier
import app.reelbox.tv.data.Kind
import app.reelbox.tv.data.Library
import app.reelbox.tv.data.LoadState
import app.reelbox.tv.data.PersonRef
import app.reelbox.tv.data.Services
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
import app.reelbox.tv.ui.components.SectionTitle
import app.reelbox.tv.ui.components.VSpace
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Composable
fun MainScreen(vm: AppViewModel) {
    val load by Graph.catalog.state.collectAsState()
    val catalog by Graph.catalog.catalog.collectAsState()
    Row(Modifier.fillMaxSize()) {
        NavRail(vm)
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (catalog.isEmpty && vm.tab != Tab.SETTINGS) {
                when (val l = load) {
                    is LoadState.Loading -> Centered(l.step)
                    is LoadState.Failed -> Centered("Couldn't load playlist:\n${l.message}\n\nCheck it under Settings → Playlists.")
                    else -> Centered("Loading…")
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

@Composable
private fun NavRail(vm: AppViewModel) {
    val accent = MaterialTheme.colorScheme.primary
    Column(
        Modifier.width(148.dp).fillMaxHeight()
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
            Text(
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
                Text(
                    p?.name ?: "", Modifier.padding(start = 8.dp), color = if (focused) GoldTokens.TextHi else GoldTokens.TextDim,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        VSpace(6.dp)
        val initial = remember { FocusRequester() }
        Tab.entries.forEach { t ->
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
                        t.label, Modifier.padding(start = 9.dp),
                        color = if (focused || selected) GoldTokens.TextHi else GoldTokens.TextDim,
                        fontWeight = if (focused || selected) FontWeight.SemiBold else FontWeight.Normal,
                        style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                    )
                }
            }
        }
        app.reelbox.tv.ui.components.VpnBadge(Modifier.padding(start = 6.dp, top = 10.dp))
        LaunchedEffect(Unit) { runCatching { initial.requestFocus() } }
    }
}

// ============================ HOME ============================

private val HOME_GENRES = listOf("Action", "Comedy", "Anime", "Sci-Fi", "Thriller", "Horror", "Drama", "Crime", "Animation", "Documentary", "Romance", "Family")

@Composable
fun HomeTab(vm: AppViewModel) {
    val lib = Graph.library
    val p = vm.profile
    val catalog by Graph.catalog.catalog.collectAsState()
    val state by Graph.store.state.collectAsState()
    val pdata = p?.let { state.profileData[it.id] }
    var hero by remember { mutableStateOf<CatalogItem?>(null) }

    val rows by produceState(emptyList<Library.Row>(), catalog, p, vm.trending, pdata) {
        while (true) {
            value = withContext(Dispatchers.Default) { buildHomeRows(vm) }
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
    var hero by remember(kind) { mutableStateOf<CatalogItem?>(null) }

    val rows by produceState(emptyList<Library.Row>(), catalog, p, pdata, kind) {
        while (true) {
            value = withContext(Dispatchers.Default) { buildBrowseRows(vm, kind) }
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
            if (rows.isEmpty()) Centered("Picking the good stuff…")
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
    val all by produceState(emptyList<CatalogItem>(), catalog, p, kind, allLanguages, metaVersion / 200) {
        val everyLanguage = allLanguages
        value = withContext(Dispatchers.Default) {
            val src = if (kind == Kind.MOVIE) lib.movies(p) else lib.series(p)
            if (everyLanguage) src else src.filter { lib.recommendable(it) }
        }
    }
    val genreCounts by produceState(emptyList<Pair<String, Int>>(), all, metaVersion / 200) {
        val src = all
        value = withContext(Dispatchers.Default) {
            val counts = HashMap<String, Int>()
            src.forEach { i -> lib.genres(i).forEach { counts[it] = (counts[it] ?: 0) + 1 } }
            GenreClassifier.MOVIE_GENRES.filter { (counts[it] ?: 0) > 0 }.map { it to counts[it]!! }
        }
    }
    val shown by produceState(emptyList<CatalogItem>(), all, genre, sort, metaVersion / 200) {
        val src = all
        val g0 = genre
        val s0 = sort
        value = withContext(Dispatchers.Default) {
            val f = g0?.let { g -> src.filter { g in lib.genres(it) } } ?: src
            when (s0) {
                Sort.RATING -> f.sortedWith(compareByDescending<CatalogItem> { lib.quality(it) }.thenByDescending { lib.sortValue(it) })
                Sort.ADDED -> f.sortedByDescending { it.added }
                Sort.AZ -> f.sortedBy { it.title.lowercase() }
                Sort.YEAR -> f.sortedByDescending { lib.year(it) ?: 0 }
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

    Row(Modifier.fillMaxSize()) {
        // ---- Left: search, sort and genres (TiviMate-style list) ----
        LazyColumn(
            Modifier.width(176.dp).fillMaxHeight()
                .background(GoldTokens.Panel.copy(alpha = 0.7f))
                .drawBehind { drawRect(GoldTokens.Line, topLeft = Offset(size.width - 1.dp.toPx(), 0f), size = Size(1.dp.toPx(), size.height)) },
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
                BrowseListItem(if (allLanguages) "🌐  All languages" else "🌐  English first", selected = false, onClick = {
                    allLanguages = !allLanguages
                })
            }
            item(key = "gap") { VSpace(8.dp) }
            item(key = "all") {
                BrowseListItem(
                    "All", count = all.size, selected = genre == null,
                    onClick = { genre = null; pendingSet = false },
                    onFocused = { pendingGenre = null; pendingSet = true },
                )
            }
            items(genreCounts, key = { "g_" + it.first }) { (g, n) ->
                BrowseListItem(
                    g, count = n, selected = genre == g,
                    onClick = { genre = g; pendingSet = false },
                    onFocused = { pendingGenre = g; pendingSet = true },
                )
            }
        }

        // ---- Right: info line + compact poster grid (several rows visible at once) ----
        Column(Modifier.weight(1f).fillMaxHeight().padding(top = 18.dp)) {
            Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(genre ?: "All", style = MaterialTheme.typography.titleLarge, color = GoldTokens.TextHi)
                Text(
                    "  ·  ${shown.size} titles  ·  ${sort.label}  ·  ${if (allLanguages) "all languages" else "English + acclaimed"}",
                    color = GoldTokens.TextFaint, fontSize = 13.sp,
                )
            }
            val f = focusedTitle
            Text(
                if (f != null) listOfNotNull(f.title, lib.year(f)?.toString()).joinToString("  ·  ") else " ",
                Modifier.padding(start = 24.dp, top = 4.dp, end = 24.dp),
                color = GoldTokens.TextDim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (all.isNotEmpty() && shown.isEmpty()) {
                Centered("Nothing in this genre yet")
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

/** One row in the Movies/Series left list: label, optional count, highlighted when selected. */
@Composable
private fun BrowseListItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    count: Int? = null,
    onFocused: (() -> Unit)? = null,
) {
    Focusable(onClick, Modifier.fillMaxWidth(), onFocused = onFocused, shape = GoldTokens.ShapeS, focusScale = 1.03f) { focused ->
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

@Composable
fun SearchTab(vm: AppViewModel) {
    val lib = Graph.library
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<CatalogItem>>(emptyList()) }
    var people by remember { mutableStateOf<List<PersonRef>>(emptyList()) }
    LaunchedEffect(query) {
        delay(250)
        val q = query
        results = withContext(Dispatchers.Default) { lib.search(q, vm.profile) }
        people = withContext(Dispatchers.Default) { lib.searchPeople(q) }
    }
    Column(Modifier.fillMaxSize().padding(top = 24.dp)) {
        Box(Modifier.padding(horizontal = 40.dp).width(600.dp)) {
            Field("Search movies, series, channels, people… (typos are fine)", query) { query = it }
        }
        PhoneRemoteHint(Modifier.padding(start = 40.dp, top = 2.dp))
        if (people.isNotEmpty()) {
            SectionTitle("People", Modifier.padding(start = 40.dp))
            LazyRow(contentPadding = PaddingValues(horizontal = 40.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(people, key = { it.name }) { person -> PersonCard(person) { vm.push(Screen.Person(person.id, person.name)) } }
            }
        }
        if (query.isNotBlank() && results.isEmpty()) Centered("Nothing found for \"$query\"", Modifier.height(200.dp))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp * LocalAppearance.current.cardScale),
            contentPadding = PaddingValues(horizontal = 40.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(results, key = { it.key }) { item -> PosterCard(item, onClick = { vm.open(item) }) }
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
