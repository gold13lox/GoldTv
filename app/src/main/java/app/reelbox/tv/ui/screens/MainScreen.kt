package app.reelbox.tv.ui.screens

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.Graph
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.GenreClassifier
import app.reelbox.tv.data.Kind
import app.reelbox.tv.data.Library
import app.reelbox.tv.data.LoadState
import app.reelbox.tv.data.PersonRef
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.LocalAppearance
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
    Column(
        Modifier.width(190.dp).fillMaxHeight().background(Color.Black.copy(alpha = 0.35f)).padding(vertical = 28.dp, horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val p = vm.profile
        Focusable(onClick = { vm.reset(Screen.Profiles) }, modifier = Modifier.fillMaxWidth()) { focused ->
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(30.dp).background(Color(p?.color ?: 0xFF555555), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                    Text(p?.name?.take(1)?.uppercase() ?: "?", fontWeight = FontWeight.Bold)
                }
                Text(p?.name ?: "", Modifier.padding(start = 10.dp), color = if (focused) Color.White else Color.White.copy(alpha = 0.7f), maxLines = 1)
            }
        }
        VSpace(18.dp)
        val initial = remember { FocusRequester() }
        Tab.entries.forEach { t ->
            val selected = vm.tab == t
            Focusable(
                onClick = { vm.tab = t },
                modifier = Modifier.fillMaxWidth().then(if (selected) Modifier.focusRequester(initial) else Modifier),
                focusScale = 1.03f,
            ) { focused ->
                Box(
                    Modifier.fillMaxWidth()
                        .background(if (focused) Color.White else if (selected) Color.White.copy(alpha = 0.1f) else Color.Transparent)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(
                        t.label, color = if (focused) Color.Black else if (selected) Color.White else Color.White.copy(alpha = 0.65f),
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
        app.reelbox.tv.ui.components.VpnBadge(Modifier.padding(start = 8.dp, top = 14.dp))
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
            Hero(hero, Modifier.height(270.dp).fillMaxWidth())
            if (rows.isEmpty()) Centered("Building your home screen…")
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 60.dp)) {
                items(rows, key = { it.title }) { row ->
                    ItemRow(
                        row,
                        onClick = { vm.open(it) },
                        onFocused = { hero = it },
                        onLongClick = { vm.toggleFavorite(it.key); vm.say(if (vm.isFavorite(it.key)) "Added to My list" else "Removed from My list") },
                        progress = { item -> p?.let { pr -> Graph.store.data(pr.id).history[item.key]?.fraction } },
                    )
                }
            }
        }
    }
}

private fun buildHomeRows(vm: AppViewModel): List<Library.Row> {
    val lib = Graph.library
    val p = vm.profile ?: return emptyList()
    val movies = lib.movies(p)
    val series = lib.series(p)
    val rows = ArrayList<Library.Row>()
    rows += Library.Row("Continue watching", lib.continueWatching(p.id))
    val trending = lib.itemsForCredits(vm.trending, p).take(10)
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
    return rows.filter { it.items.isNotEmpty() }
}

/** Big title area at the top that follows whatever is focused. */
@Composable
fun Hero(item: CatalogItem?, modifier: Modifier = Modifier) {
    val lib = Graph.library
    Column(modifier.padding(start = 40.dp, top = 30.dp, end = 160.dp)) {
        if (item == null) return@Column
        val m = Graph.meta.get(item.key)
        if (m?.logo != null) {
            AsyncImage(model = m.logo, contentDescription = item.title, modifier = Modifier.heightIn(max = 90.dp).width(360.dp), contentScale = ContentScale.Fit, alignment = Alignment.CenterStart)
        } else {
            Text(item.title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        VSpace(8.dp)
        MetaLine(item)
        VSpace(8.dp)
        Text(lib.plot(item) ?: "", color = Color.White.copy(alpha = 0.8f), maxLines = 3, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
    }
}

/** "2021 · Sci-Fi, Drama · 2h 35m · IMDb 8.0 · RT 83% · TMDB 7.8 · 4K" */
@Composable
fun MetaLine(item: CatalogItem) {
    val lib = Graph.library
    val m = Graph.meta.get(item.key)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        lib.year(item)?.let { Text("$it", color = Color.White.copy(alpha = 0.8f)) }
        val g = lib.genres(item).take(3)
        if (g.isNotEmpty()) Text(g.take(2).joinToString(", "), color = Color.White.copy(alpha = 0.8f), maxLines = 1)
        m?.runtimeMin?.takeIf { it > 0 }?.let { Text(if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m", color = Color.White.copy(alpha = 0.8f)) }
        m?.seasons?.let { Text(if (it == 1) "1 season" else "$it seasons", color = Color.White.copy(alpha = 0.8f)) }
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

// ============================ BROWSE ============================

private enum class Sort(val label: String) { RATING("Top rated"), ADDED("Recently added"), AZ("A–Z"), YEAR("Newest") }

@Composable
fun BrowseTab(vm: AppViewModel, kind: Kind) {
    val lib = Graph.library
    val catalog by Graph.catalog.catalog.collectAsState()
    val metaVersion by Graph.meta.version.collectAsState()
    val p = vm.profile
    var genre by remember(kind) { mutableStateOf<String?>(null) }
    var sort by remember(kind) { mutableStateOf(Sort.RATING) }

    // Filtering, counting and sorting 50k+ titles freezes a Fire TV Stick for a second or more:
    // done on a background thread, the grid fills in when it's ready.
    val all by produceState(emptyList<CatalogItem>(), catalog, p, kind) {
        value = withContext(Dispatchers.Default) { if (kind == Kind.MOVIE) lib.movies(p) else lib.series(p) }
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
                Sort.RATING -> f.sortedByDescending { lib.sortValue(it) }
                Sort.ADDED -> f.sortedByDescending { it.added }
                Sort.AZ -> f.sortedBy { it.title.lowercase() }
                Sort.YEAR -> f.sortedByDescending { lib.year(it) ?: 0 }
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(top = 24.dp)) {
        Text(if (kind == Kind.MOVIE) "Movies" else "Series", Modifier.padding(start = 40.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        LazyRow(contentPadding = PaddingValues(horizontal = 40.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Chip("All (${all.size})", genre == null, { genre = null }) }
            items(genreCounts, key = { it.first }) { (g, n) -> Chip("$g ($n)", genre == g, { genre = g }) }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Sort.entries) { s -> Chip(s.label, sort == s, { sort = s }) }
        }
        val w = 140.dp * LocalAppearance.current.cardScale
        LazyVerticalGrid(
            columns = GridCells.Adaptive(w + 16.dp),
            contentPadding = PaddingValues(horizontal = 40.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(shown, key = { it.key }) { item ->
                PosterCard(
                    item, onClick = { vm.open(item) }, baseWidth = 140.dp,
                    onLongClick = { vm.toggleFavorite(item.key); vm.say(if (vm.isFavorite(item.key)) "Added to My list" else "Removed from My list") },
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
            Box(Modifier.fillMaxSize().background(Color(0xFF2A2A33)), contentAlignment = Alignment.Center) {
                if (person.photo != null) AsyncImage(model = person.photo, contentDescription = person.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Text(person.name.split(' ').mapNotNull { it.firstOrNull() }.take(2).joinToString(""), fontSize = 28.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text(person.name, Modifier.padding(top = 6.dp), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        person.role?.let { Text(it, fontSize = 11.sp, color = Color.White.copy(alpha = 0.5f), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}
