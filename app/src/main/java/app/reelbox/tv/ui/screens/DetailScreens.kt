package app.reelbox.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.reelbox.tv.Graph
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.Episode
import app.reelbox.tv.data.EpisodeMeta
import app.reelbox.tv.data.Library
import app.reelbox.tv.data.PersonDetails
import app.reelbox.tv.data.PersonRef
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.GoldTokens
import app.reelbox.tv.ui.PlayRequest
import app.reelbox.tv.ui.Screen
import app.reelbox.tv.ui.components.Backdrop
import app.reelbox.tv.ui.components.Centered
import app.reelbox.tv.ui.components.Chip
import app.reelbox.tv.ui.components.Focusable
import app.reelbox.tv.ui.components.ItemRow
import app.reelbox.tv.ui.components.PosterCard
import app.reelbox.tv.ui.components.SectionTitle
import app.reelbox.tv.ui.components.TvButton
import app.reelbox.tv.ui.components.VSpace
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ============================ MOVIE ============================

@Composable
fun MovieScreen(vm: AppViewModel, key: String) {
    val lib = Graph.library
    val item = Graph.catalog.catalog.collectAsState().value.byKey[key] ?: return Centered("This title is no longer in your playlist")
    val meta by produceState(Graph.meta.get(key), key) { value = Graph.meta.ensure(item) ?: value }
    val state by Graph.store.state.collectAsState()
    val p = vm.profile
    val progress = p?.let { state.profileData[it.id]?.history?.get(key) }
    var showSources by remember { mutableStateOf(false) }
    val playFocus = remember { FocusRequester() }
    // Scans the whole movie library: off the main thread so opening a title doesn't stall the remote.
    val similar by produceState(emptyList<CatalogItem>(), item, meta) {
        value = withContext(Dispatchers.Default) {
            val g = lib.genres(item).toSet()
            lib.topRated(lib.movies(p).filter { it.key != key && lib.genres(it).any { x -> x in g } }, 25)
        }
    }

    Box(Modifier.fillMaxSize()) {
        Backdrop(lib.backdrop(item))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 60.dp, bottom = 60.dp)) {
            item {
                Column(Modifier.padding(horizontal = 56.dp).fillMaxWidth(0.75f)) {
                    TitleOrLogo(item)
                    VSpace(10.dp)
                    MetaLine(item)
                    VSpace(14.dp)
                    Text(lib.plot(item) ?: "", color = Color.White.copy(alpha = 0.85f), maxLines = 6, overflow = TextOverflow.Ellipsis)
                    meta?.directors?.takeIf { it.isNotEmpty() }?.let { d ->
                        VSpace(10.dp)
                        Text("Director: " + d.joinToString { it.name }, color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
                    }
                    VSpace(22.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val resumable = progress != null && progress.fraction in 0.02f..0.95f
                        TvButton(
                            if (resumable) "▶  Resume" else "▶  Play", { vm.playMovie(item) },
                            Modifier.focusRequester(playFocus), primary = true,
                        )
                        if (resumable) TvButton("From start", { vm.playMovie(item, fromStart = true) })
                        TvButton(if (vm.isFavorite(key)) "✓ My list" else "+ My list", { vm.toggleFavorite(key) })
                        if (item.variants.size > 1) TvButton("Sources (${item.variants.size})", { showSources = true })
                    }
                }
            }
            val people = (meta?.cast.orEmpty() + meta?.directors.orEmpty())
                .ifEmpty { item.cast.map { PersonRef(0, it) } + listOfNotNull(item.director?.let { PersonRef(0, it, "Director") }) }
            if (people.isNotEmpty()) item { PeopleRow(vm, people) }
            item { ItemRow(Library.Row("More like this", similar), onClick = { vm.open(it) }) }
        }
    }
    LaunchedEffect(Unit) { delay(150); runCatching { playFocus.requestFocus() } }

    if (showSources) {
        SourcesDialog(item, onDismiss = { showSources = false }) { chosen ->
            showSources = false
            val resume = progress?.positionMs ?: 0L
            vm.push(Screen.Player(PlayRequest(item.key, item.title, null, listOf(chosen) + item.variants.filter { it != chosen }, resume, showKey = item.key)))
        }
    }
}

@Composable
private fun TitleOrLogo(item: CatalogItem) {
    val logo = Graph.meta.get(item.key)?.logo
    if (logo != null) AsyncImage(model = logo, contentDescription = item.title, modifier = Modifier.heightIn(max = 110.dp).width(420.dp), contentScale = ContentScale.Fit, alignment = Alignment.CenterStart)
    else Text(item.title, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black)
}

@Composable
fun PeopleRow(vm: AppViewModel, people: List<PersonRef>) {
    Column {
        SectionTitle("Cast & crew", Modifier.padding(start = 56.dp, top = 24.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 56.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(people.distinctBy { it.name }, key = { it.name }) { person ->
                PersonCard(person) { vm.push(Screen.Person(person.id, person.name)) }
            }
        }
    }
}

@Composable
private fun SourcesDialog(item: CatalogItem, onDismiss: () -> Unit, onPick: (app.reelbox.tv.data.StreamVariant) -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.width(560.dp).background(GoldTokens.Elevated, GoldTokens.ShapeL).padding(20.dp).verticalScroll(rememberScrollState())) {
            Text("Choose a source", style = MaterialTheme.typography.titleLarge)
            VSpace(10.dp)
            item.variants.forEach { v ->
                Focusable({ onPick(v) }, Modifier.fillMaxWidth().padding(vertical = 4.dp), focusScale = 1.02f) { f ->
                    Column(Modifier.fillMaxWidth().background(if (f) GoldTokens.focusFill(MaterialTheme.colorScheme.primary) else Color.White.copy(alpha = 0.06f)).padding(12.dp)) {
                        Text((v.quality.label.ifEmpty { "Unknown quality" }), fontWeight = FontWeight.Bold, color = GoldTokens.TextHi)
                        Text(v.rawName + if (v.category.isNotEmpty()) "  ·  ${v.category}" else "", fontSize = 12.sp, color = GoldTokens.TextDim, maxLines = 1)
                    }
                }
            }
        }
    }
}

// ============================ SERIES ============================

@Composable
fun SeriesScreen(vm: AppViewModel, key: String) {
    val lib = Graph.library
    val item = Graph.catalog.catalog.collectAsState().value.byKey[key] ?: return Centered("This series is no longer in your playlist")
    val src = Graph.store.state.value.source
    val state by Graph.store.state.collectAsState()
    val p = vm.profile
    val pdata = p?.let { state.profileData[it.id] }
    val history = pdata?.history?.get(key)

    val meta by produceState(Graph.meta.get(key), key) { value = Graph.meta.ensure(item) ?: value }
    val episodes by produceState<List<Episode>?>(null, key) {
        value = if (src == null) item.episodes else runCatching { Graph.catalog.episodes(item, src) }.getOrDefault(item.episodes)
    }
    val eps = episodes
    val seasons = remember(eps) { eps?.map { it.season }?.distinct()?.sorted().orEmpty() }
    var season by remember(eps) { mutableStateOf(history?.season ?: seasons.firstOrNull() ?: 1) }
    val seasonMeta by produceState(emptyMap<Int, EpisodeMeta>(), meta, season) { value = Graph.meta.season(meta, season) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var focusTarget by remember { mutableStateOf<String?>(null) }
    var jumpOpen by remember { mutableStateOf(false) }
    val playFocus = remember { FocusRequester() }

    val inSeason = eps?.filter { it.season == season }.orEmpty()
    val resumeIndex = eps?.indexOfFirst { it.id == history?.episodeId } ?: -1
    // If the last episode was finished, offer the next one.
    val nextIndex = when {
        resumeIndex < 0 -> 0
        (history?.fraction ?: 0f) > 0.92f -> (resumeIndex + 1).coerceAtMost((eps?.size ?: 1) - 1)
        else -> resumeIndex
    }

    Box(Modifier.fillMaxSize()) {
        Backdrop(lib.backdrop(item))
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 50.dp, bottom = 60.dp)) {
            item {
                Column(Modifier.padding(horizontal = 56.dp).fillMaxWidth(0.8f)) {
                    TitleOrLogo(item)
                    VSpace(10.dp)
                    MetaLine(item)
                    VSpace(12.dp)
                    Text(lib.plot(item) ?: "", color = Color.White.copy(alpha = 0.85f), maxLines = 4, overflow = TextOverflow.Ellipsis)
                    VSpace(20.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (eps == null) Text("Loading episodes…", color = Color.White.copy(alpha = 0.6f))
                        else if (eps.isEmpty()) Text("No episodes found", color = Color.White.copy(alpha = 0.6f))
                        else {
                            val e = eps[nextIndex]
                            TvButton(
                                (if (resumeIndex >= 0) "▶  Continue S${e.season}·E${e.number}" else "▶  Play S${e.season}·E${e.number}"),
                                { vm.playEpisode(item, eps, nextIndex) }, Modifier.focusRequester(playFocus), primary = true,
                            )
                            TvButton("Jump to episode", { jumpOpen = true })
                        }
                        TvButton(if (vm.isFavorite(key)) "✓ My list" else "+ My list", { vm.toggleFavorite(key) })
                    }
                    if (seasons.size > 1) {
                        VSpace(20.dp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(seasons) { s -> Chip("Season $s", s == season, { season = s }) }
                        }
                    }
                    VSpace(10.dp)
                }
            }
            items(inSeason, key = { it.id }) { ep ->
                val idx = eps!!.indexOf(ep)
                val fr = remember { FocusRequester() }
                LaunchedEffect(focusTarget) { if (focusTarget == ep.id) { runCatching { fr.requestFocus() }; focusTarget = null } }
                EpisodeRow(
                    ep, seasonMeta[ep.number], pdata?.episodeProgress?.get(ep.id) ?: 0f,
                    Modifier.focusRequester(fr), fallbackImage = lib.backdrop(item),
                ) { vm.playEpisode(item, eps, idx) }
            }
            val people = meta?.cast.orEmpty() + meta?.directors.orEmpty()
            if (people.isNotEmpty()) item { PeopleRow(vm, people) }
        }
    }
    LaunchedEffect(eps != null) { if (eps != null) { delay(150); runCatching { playFocus.requestFocus() } } }

    if (jumpOpen && eps != null) {
        JumpDialog(onDismiss = { jumpOpen = false }) { n ->
            jumpOpen = false
            // Number within the current season first, then absolute episode number (One Piece style).
            val target = inSeason.firstOrNull { it.number == n } ?: eps.firstOrNull { it.number == n } ?: eps.getOrNull(n - 1)
            if (target == null) vm.say("Episode $n not found")
            else {
                season = target.season
                scope.launch {
                    val i = eps.filter { it.season == target.season }.indexOf(target)
                    listState.scrollToItem(i + 1)
                    focusTarget = target.id
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(
    ep: Episode,
    em: EpisodeMeta?,
    progress: Float,
    modifier: Modifier,
    fallbackImage: String?,
    onClick: () -> Unit,
) {
    Focusable(onClick, modifier.padding(horizontal = 56.dp, vertical = 6.dp).fillMaxWidth(0.8f), focusScale = 1.02f) { focused ->
        Row(
            Modifier.fillMaxWidth().background(if (focused) GoldTokens.focusFill(MaterialTheme.colorScheme.primary) else Color.White.copy(alpha = 0.04f)).padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(Modifier.width(210.dp).aspectRatio(16f / 9f).background(GoldTokens.Raised, RoundedCornerShape(8.dp))) {
                val img = em?.still ?: ep.still ?: fallbackImage
                if (img != null) AsyncImage(model = img, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                if (progress > 0f) {
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.Black.copy(alpha = 0.6f))) {
                        Box(Modifier.fillMaxWidth(progress).height(4.dp).background(MaterialTheme.colorScheme.primary))
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${ep.number}. ${em?.name ?: ep.title}", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    em?.imdb?.let { RatingPill("IMDb", "%.1f".format(it), Color(0xFFF5C518), Color.Black) }
                    (em?.tmdb ?: ep.rating)?.let { RatingPill("TMDB", "%.1f".format(it), Color(0xFF01B4E4), Color.Black) }
                    ep.durationSecs?.takeIf { it > 0 }?.let { Text("${it / 60} min", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp) }
                    if (progress > 0.92f) Text("✓ Watched", color = Color(0xFF6AE08A), fontSize = 12.sp)
                }
                VSpace(6.dp)
                Text(em?.overview ?: ep.plot ?: "", color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun JumpDialog(onDismiss: () -> Unit, onJump: (Int) -> Unit) {
    var n by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.width(380.dp).background(GoldTokens.Elevated, GoldTokens.ShapeL).padding(24.dp)) {
            Text("Jump to episode", style = MaterialTheme.typography.titleLarge)
            Text("Episode number in this season, or the overall number for long-running shows.", color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
            Field("Episode number", n, KeyboardType.Number) { n = it.filter(Char::isDigit).take(5) }
            VSpace(8.dp)
            TvButton("Go", { n.toIntOrNull()?.let(onJump) }, primary = true)
        }
    }
}

// ============================ PERSON ============================

@Composable
fun PersonScreen(vm: AppViewModel, id: Int, name: String) {
    val lib = Graph.library
    val p = vm.profile
    val details by produceState<PersonDetails?>(null, id) { value = Graph.meta.person(id) }
    val d = details
    val titles = remember(d, name) { if (d != null && d.credits.isNotEmpty()) lib.itemsForCredits(d.credits, p) else lib.itemsForName(name, p) }

    Column(Modifier.fillMaxSize().padding(top = 40.dp)) {
        Row(Modifier.padding(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Box(Modifier.size(140.dp, 200.dp).background(GoldTokens.Raised, RoundedCornerShape(12.dp))) {
                d?.photo?.let { AsyncImage(model = it, contentDescription = name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            }
            Column(Modifier.weight(1f)) {
                Text(d?.name?.ifBlank { name } ?: name, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black)
                VSpace(8.dp)
                Text("${titles.size} title${if (titles.size == 1) "" else "s"} in your playlist", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                VSpace(8.dp)
                Text(d?.bio ?: "", color = Color.White.copy(alpha = 0.7f), maxLines = 5, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
            }
        }
        if (titles.isEmpty()) Centered("Nothing with $name in your playlist yet.")
        else LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp), contentPadding = PaddingValues(48.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(titles, key = { it.key }) { item -> PosterCard(item, onClick = { vm.open(item) }) }
        }
    }
}
