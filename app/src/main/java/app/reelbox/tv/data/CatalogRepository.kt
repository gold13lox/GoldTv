package app.reelbox.tv.data

import android.content.Context
import app.reelbox.tv.Graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

sealed interface LoadState {
    data object Idle : LoadState
    data class Loading(val step: String) : LoadState
    data object Ready : LoadState
    data class Failed(val message: String) : LoadState
}

/**
 * Loads a playlist, cleans names, merges duplicates into one title with several
 * quality variants, and classifies genres.
 *
 * Start-up is stale-while-revalidate: when a cached catalog exists for the playlist it is shown at
 * once (state = Ready) and, if older than 12 h, refreshed silently in the background. Only a first
 * run (no cache) or an explicit refresh (force = true) downloads in the foreground.
 */
class CatalogRepository(private val context: Context) {

    val catalog = MutableStateFlow(Catalog())
    val state = MutableStateFlow<LoadState>(LoadState.Idle)
    /** True while a silent background refresh runs behind a cached catalog that is already shown. */
    val refreshing = MutableStateFlow(false)

    /** What the provider answered when its movie / series list came back empty (shown in Settings); null = fine. */
    val vodNote = MutableStateFlow<String?>(null)
    private val episodeCache = ConcurrentHashMap<String, List<Episode>>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** One download/parse at a time: two copies of a 100k-entry playlist would not fit in RAM. */
    private val fetchLock = Mutex()
    /** Two quick refresh() calls at start-up must not both decode the cache file. */
    private val openLock = Mutex()
    @Volatile private var backgroundJob: Job? = null
    /** Playlist whose titles are in [catalog], and when they were downloaded. */
    @Volatile private var loadedFor: String? = null
    @Volatile private var fetchedAt: Long = 0

    private fun sourceId(src: SourceConfig) = "${src.type}|${src.url}|${src.username}|${src.password}"

    private fun cacheStem(src: SourceConfig) = "catalog_${(src.url + src.username).hashCode().toUInt()}"

    /** Compact binary cache (see [CatalogCache]): opens several times faster than the old JSON file. */
    private fun cacheFile(src: SourceConfig) = File(context.filesDir, cacheStem(src) + ".bin")

    /** Cache written by versions up to 0.1.134; read once, then replaced by [cacheFile]. */
    private fun legacyCacheFile(src: SourceConfig) = File(context.filesDir, cacheStem(src) + ".json")

    suspend fun load(src: SourceConfig, settings: AppSettings, force: Boolean = false) {
        withContext(Dispatchers.IO) { loadImpl(src, settings, force) }
    }

    private suspend fun loadImpl(src: SourceConfig, settings: AppSettings, force: Boolean) {
        val id = sourceId(src)

        if (loadedFor != id) {
            // Switching playlists: never keep showing the previous playlist's titles.
            backgroundJob?.cancel()
            if (loadedFor != null) {
                catalog.value = Catalog()
                episodeCache.clear()
                loadedFor = null
            }
        }

        if (!force) {
            if (loadedFor != id) openLock.withLock {
                val file = cacheFile(src)
                val legacy = legacyCacheFile(src)
                if (loadedFor != id && (file.exists() || legacy.exists())) {
                    state.value = LoadState.Loading("Opening library…")
                    val modified = if (file.exists()) file.lastModified() else legacy.lastModified()
                    val cached = readCache(src)
                    if (cached != null && !cached.isEmpty) {
                        catalog.value = cached
                        loadedFor = id
                        fetchedAt = cached.loadedAt.takeIf { it > 0 } ?: modified
                    }
                }
            }
            if (loadedFor == id) {
                state.value = LoadState.Ready
                val age = System.currentTimeMillis() - fetchedAt
                // A saved library with channels but not one movie or series means the provider's movie list
                // came back empty last time: fetch again now instead of waiting until the copy is old.
                val noVod = src.type == SourceType.XTREAM && catalog.value.movies.isEmpty() && catalog.value.series.isEmpty()
                if (age !in 0 until MAX_AGE_MS || noVod) refreshInBackground(src, settings)
                return
            }
        }

        // No usable cache, or the user asked for a refresh: download in the foreground.
        backgroundJob?.cancel()
        fetchLock.withLock { fetch(src, settings, foreground = true) }
    }

    private fun refreshInBackground(src: SourceConfig, settings: AppSettings) {
        if (backgroundJob?.isActive == true) return
        backgroundJob = scope.launch {
            // Let the app start first: downloading and re-sorting a 100k-entry playlist right at launch
            // fights the first screens for CPU and memory on a Fire TV Stick.
            delay(BACKGROUND_REFRESH_DELAY_MS)
            refreshing.value = true
            try {
                fetchLock.withLock { fetch(src, settings, foreground = false) }
            } finally {
                refreshing.value = false
            }
        }
    }

    /**
     * Downloads and builds the catalog, publishes it and writes the cache. In the background
     * (foreground = false) progress and errors are not shown: the cached catalog stays on screen.
     */
    private suspend fun fetch(src: SourceConfig, settings: AppSettings, foreground: Boolean) {
        val id = sourceId(src)
        val progress: (String) -> Unit = { if (foreground) state.value = LoadState.Loading(it) }
        try {
            val raw = withContext(Dispatchers.IO) {
                when (src.type) {
                    SourceType.XTREAM -> loadXtream(src, settings, progress, lowPriority = !foreground)
                    SourceType.M3U -> loadM3u(src, progress, lowPriority = !foreground)
                }
            }
            progress("Merging duplicates and sorting genres…")
            var built = withContext(Dispatchers.Default) { DiskIo.lowPriority(!foreground) { build(raw) } }
            raw.clear()
            coroutineContext.ensureActive()
            // The provider sent no movies and no series this time, but we have them from before: keep those.
            val had = catalog.value
            if (loadedFor == id && built.movies.isEmpty() && built.series.isEmpty() && (had.movies.isNotEmpty() || had.series.isNotEmpty())) {
                built = built.copy(movies = had.movies, series = had.series)
            }

            val unchanged = withContext(Dispatchers.Default) {
                val cur = catalog.value
                loadedFor == id && cur.live == built.live && cur.movies == built.movies && cur.series == built.series
            }
            if (!unchanged) {
                catalog.value = built
                episodeCache.clear()
            }
            loadedFor = id
            fetchedAt = built.loadedAt
            state.value = LoadState.Ready
            withContext(Dispatchers.IO) { runCatching { DiskIo.lowPriority(!foreground) { writeCache(src, built) } } }
            if (!foreground && !unchanged) notifyRefreshed(src, built)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            // Background: keep showing the cached catalog and try again on the next launch.
            if (foreground) state.value = LoadState.Failed(t.message ?: t.javaClass.simpleName)
        }
    }

    /** A silent refresh changed the playlist: let metadata and the TV guide catch up. */
    private fun notifyRefreshed(src: SourceConfig, c: Catalog) {
        runCatching {
            Graph.meta.enrichAll(c.movies.sortedByDescending { it.added } + c.series.sortedByDescending { it.added })
        }
        runCatching {
            val url = src.epgUrl.ifBlank { if (src.type == SourceType.XTREAM) XtreamClient(src).xmltvUrl() else "" }
            Graph.epg.onChannelsChanged(url, c.live)
        }
    }

    /**
     * The cached catalog of [src]: the binary cache, or (once, after updating from 0.1.134 or older)
     * the old JSON cache, which is then rewritten in the binary format in the background.
     */
    private fun readCache(src: SourceConfig): Catalog? {
        val file = cacheFile(src)
        CatalogCache.read(file)?.let { return it }
        val legacy = legacyCacheFile(src)
        if (!legacy.exists()) return null
        val old = readLegacyCache(legacy) ?: return null
        scope.launch { runCatching { DiskIo.lowPriority { writeCache(src, old) } } }
        return old
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun readLegacyCache(file: File): Catalog? = try {
        // Decoded straight from the file: no 50 MB String copy of the JSON in memory.
        BufferedInputStream(FileInputStream(file), 1 shl 16).use { Net.json.decodeFromStream(Catalog.serializer(), it) }
    } catch (t: Throwable) {
        // Corrupt or written by an incompatible version: drop it and download again.
        file.delete()
        null
    }

    /** One writer at a time: both writers go through the same "<file>.tmp". */
    private val cacheWriteLock = Any()

    private fun writeCache(src: SourceConfig, c: Catalog) {
        synchronized(cacheWriteLock) {
            val file = cacheFile(src)
            // Never replace a newer download with the older catalog a migration still holds.
            if (file.exists() && c.loadedAt in 1 until newestWritten) return
            CatalogCache.write(file, c)
            if (c.loadedAt > newestWritten) newestWritten = c.loadedAt
            legacyCacheFile(src).delete()
        }
    }

    /** [Catalog.loadedAt] of the newest catalog written to disk in this session; guarded by [cacheWriteLock]. */
    private var newestWritten = 0L

    /** Pre-merge record straight from the provider. */
    private data class Raw(
        val kind: Kind,
        val name: String,
        val category: String,
        val url: String,
        val poster: String? = null,
        val backdrop: String? = null,
        val plot: String? = null,
        val genres: List<String> = emptyList(),
        val rating: Double? = null,
        val tmdbId: Int? = null,
        val year: Int? = null,
        val added: Long = 0,
        val streamId: Int? = null,
        val seriesId: Int? = null,
        val epgId: String? = null,
        val archiveDays: Int = 0,
        val number: Int? = null,
        val cast: List<String> = emptyList(),
        val director: String? = null,
    )

    /** Streams each Xtream list item by item; only one JSON object is decoded at a time. */
    private suspend fun loadXtream(
        src: SourceConfig,
        settings: AppSettings,
        progress: (String) -> Unit,
        lowPriority: Boolean,
    ): ArrayList<Raw> {
        val x = XtreamClient(src)
        val strings = Interner()
        progress("Signing in…")
        x.authenticate()
        val out = ArrayList<Raw>()

        progress("Loading live channels…")
        val liveCats = x.categories("live")
        x.forEachItem("get_live_streams", lowPriority) { o ->
            val id = o.int("stream_id") ?: return@forEachItem
            out += Raw(
                Kind.LIVE, o.str("name") ?: return@forEachItem, liveCats[o.str("category_id")] ?: "",
                x.liveUrl(id, settings.liveFormat), poster = o.str("stream_icon"),
                added = o.long("added") ?: 0, streamId = id, epgId = o.str("epg_channel_id"),
                archiveDays = if (o.int("tv_archive") == 1) o.int("tv_archive_duration") ?: 0 else 0,
                number = o.int("num"),
            )
            if (out.size % 5000 == 0) progress("Loading live channels… ${out.size}")
        }

        progress("Loading movies…")
        val vodCats = x.categories("vod")
        var movies = 0
        // Some providers answer the (very large) movie list with nothing now and then: ask again before giving up.
        for (attempt in 0..2) {
        if (attempt > 0) { progress("Loading movies… (trying again)"); delay(3000) }
        x.forEachItem("get_vod_streams", lowPriority) { o ->
            val id = o.int("stream_id") ?: return@forEachItem
            out += Raw(
                Kind.MOVIE, o.str("name") ?: return@forEachItem, vodCats[o.str("category_id")] ?: "",
                x.movieUrl(id, o.str("container_extension")), poster = o.str("stream_icon"),
                genres = splitList(o.str("genre"), strings), rating = o.dbl("rating")?.takeIf { it > 0 },
                tmdbId = (o.int("tmdb") ?: o.int("tmdb_id"))?.takeIf { it > 0 },
                year = o.int("year")?.takeIf { it in 1900..2100 },
                added = o.long("added") ?: 0, streamId = id, plot = o.str("plot"),
            )
            if (++movies % 5000 == 0) progress("Loading movies… $movies")
        }
        if (movies > 0) break
        }

        var note: String? = null
        if (movies == 0) note = "Movies: the provider sent ${x.peek("get_vod_streams")}."
        progress("Loading series…")
        val serCats = x.categories("series")
        var shows = 0
        for (attempt in 0..2) {
        if (attempt > 0) { progress("Loading series… (trying again)"); delay(3000) }
        x.forEachItem("get_series", lowPriority) { o ->
            val id = o.int("series_id") ?: return@forEachItem
            val backdrop = when (val b = o["backdrop_path"]) {
                is JsonArray -> (b.firstOrNull() as? JsonPrimitive)?.content
                else -> o.str("backdrop_path")
            }
            out += Raw(
                Kind.SERIES, o.str("name") ?: return@forEachItem, serCats[o.str("category_id")] ?: "", "",
                poster = o.str("cover"), backdrop = backdrop, plot = o.str("plot"),
                genres = splitList(o.str("genre"), strings), rating = o.dbl("rating")?.takeIf { it > 0 },
                tmdbId = (o.int("tmdb") ?: o.int("tmdb_id"))?.takeIf { it > 0 },
                year = (o.str("releaseDate") ?: o.str("release_date"))?.take(4)?.toIntOrNull(),
                added = o.long("last_modified") ?: 0, seriesId = id,
                cast = splitList(o.str("cast"), strings).take(10), director = strings.ofOrNull(o.str("director")),
            )
            if (++shows % 5000 == 0) progress("Loading series… $shows")
        }
        if (shows > 0) break
        }
        if (shows == 0) note = listOfNotNull(note, "Series: the provider sent ${x.peek("get_series")}.").joinToString(" ")
        vodNote.value = note
        return out
    }

    private fun splitList(s: String?, strings: Interner): List<String> {
        if (s.isNullOrEmpty()) return emptyList()
        return s.split(',', '/', '|').mapNotNull { part -> part.trim().takeIf { it.isNotEmpty() }?.let { strings.of(it) } }
    }

    /** M3U is read line by line from the response stream; the file is never held whole. */
    private suspend fun loadM3u(src: SourceConfig, progress: (String) -> Unit, lowPriority: Boolean): ArrayList<Raw> {
        progress("Downloading playlist…")
        val ctx = coroutineContext
        val strings = Interner()
        val out = ArrayList<Raw>()
        DiskIo.lowPriority(lowPriority) {
            Net.open(src.url).use { resp ->
                val reader = resp.body!!.charStream().buffered(1 shl 16)
                M3uParser.parse(reader) { e ->
                    if (out.size % 5000 == 0) {
                        ctx.ensureActive()
                        if (out.isNotEmpty()) progress("Reading playlist… ${out.size} entries")
                    }
                    val kind = M3uParser.kindOf(e)
                    out += Raw(
                        kind, e.name, strings.of(e.group), e.url, poster = e.attrs["tvg-logo"],
                        epgId = e.attrs["tvg-id"]?.takeIf { it.isNotBlank() },
                        number = e.attrs["tvg-chno"]?.toIntOrNull(),
                        archiveDays = e.attrs["catchup-days"]?.toIntOrNull() ?: 0,
                    )
                }
            }
        }
        return out
    }

    private fun build(raw: List<Raw>): Catalog {
        val groups = LinkedHashMap<String, MutableList<Pair<Raw, Normalizer.Parsed>>>()
        val episodeGroups = LinkedHashMap<String, MutableList<Pair<Raw, Normalizer.Parsed>>>()

        for (r in raw) {
            val parsed = Normalizer.parse(r.name)
            // Live: also drop copy/quality/country tags so "CA: TSN 1 HD", "TSN1 FHD", "TSN 1 (Backup)" merge.
            val p = if (r.kind == Kind.LIVE) parsed.copy(title = Normalizer.liveTitle(r.name)) else parsed
            val year = p.year ?: r.year
            // M3U series: one line per episode → group under the show.
            if (r.kind == Kind.SERIES && r.seriesId == null && p.season != null) {
                episodeGroups.getOrPut(Normalizer.key(Kind.SERIES, p.title, year)) { ArrayList() } += r to p.copy(year = year)
                continue
            }
            groups.getOrPut(Normalizer.key(r.kind, p.title, year)) { ArrayList() } += r to p.copy(year = year)
        }

        // A copy with no year joins the group that has one ("Dune" + "Dune (2021)").
        // Keys look like "movie:dune:2021"; index the dated ones by their "movie:dune" stem once,
        // instead of scanning every key for every year-less one (that was O(n²) on big playlists).
        val datedByStem = HashMap<String, MutableList<String>>()
        for (k in groups.keys) {
            if (k.startsWith("live:") || k.endsWith(":")) continue
            val i = k.lastIndexOf(':')
            if (i > 0) datedByStem.getOrPut(k.substring(0, i)) { ArrayList(1) } += k
        }
        val yearless = groups.keys.filter { it.endsWith(":") && !it.startsWith("live:") }
        for (k in yearless) {
            val match = datedByStem[k.dropLast(1)]
            if (match != null && match.size == 1) groups[match[0]]!!.addAll(groups.remove(k)!!)
        }

        val live = ArrayList<CatalogItem>()
        val movies = ArrayList<CatalogItem>()
        val series = ArrayList<CatalogItem>()

        for ((key, list) in groups) {
            val first = list.first()
            val (r0, p0) = first
            val variants = list.map { (r, _) ->
                StreamVariant(r.url, Normalizer.quality(r.name, r.category), r.name, r.category, r.streamId)
            }.sortedByDescending { it.quality.rank }
            val cats = list.map { it.first.category }.distinct()
            val item = CatalogItem(
                key = key, kind = r0.kind, title = p0.title, year = p0.year,
                poster = list.firstNotNullOfOrNull { it.first.poster?.takeIf { s -> s.startsWith("http") } },
                backdrop = list.firstNotNullOfOrNull { it.first.backdrop?.takeIf { s -> s.startsWith("http") } },
                plot = list.firstNotNullOfOrNull { it.first.plot },
                genres = GenreClassifier.classify(r0.kind, list.flatMap { it.first.genres }.distinct(), cats.joinToString(" "), p0.title),
                providerRating = list.mapNotNull { it.first.rating }.maxOrNull(),
                tmdbId = list.firstNotNullOfOrNull { it.first.tmdbId },
                variants = if (r0.kind == Kind.SERIES) emptyList() else variants,
                seriesIds = list.mapNotNull { it.first.seriesId }.distinct(),
                categories = cats,
                epgId = list.firstNotNullOfOrNull { it.first.epgId },
                archiveDays = list.maxOf { it.first.archiveDays },
                adult = list.any { Normalizer.isAdult(it.first.category, it.first.name) },
                added = list.maxOf { it.first.added },
                number = list.firstNotNullOfOrNull { it.first.number },
                cast = list.flatMap { it.first.cast }.distinct().take(12),
                director = list.firstNotNullOfOrNull { it.first.director },
            )
            when (item.kind) {
                Kind.LIVE -> live += item
                Kind.MOVIE -> movies += item
                Kind.SERIES -> series += item
            }
        }
        groups.clear()

        // Build M3U series from their episode lines.
        var order = 0L
        for ((key, list) in episodeGroups) {
            val (_, p0) = list.first()
            val eps = list.groupBy { it.second.season to it.second.episode }.map { (se, copies) ->
                Episode(
                    id = "$key#${se.first}x${se.second}", season = se.first ?: 1, number = se.second ?: 0,
                    title = "Episode ${se.second}",
                    variants = copies.map { (r, _) -> StreamVariant(r.url, Normalizer.quality(r.name, r.category), r.name, r.category) }
                        .sortedByDescending { it.quality.rank },
                )
            }.sortedWith(compareBy({ it.season }, { it.number }))
            val cats = list.map { it.first.category }.distinct()
            series += CatalogItem(
                key = key, kind = Kind.SERIES, title = p0.title, year = p0.year,
                poster = list.firstNotNullOfOrNull { it.first.poster?.takeIf { s -> s.startsWith("http") } },
                genres = GenreClassifier.classify(Kind.SERIES, emptyList(), cats.joinToString(" "), p0.title),
                episodes = eps, categories = cats, adult = list.any { Normalizer.isAdult(it.first.category) },
                added = order++,
            )
        }
        episodeGroups.clear()

        // Live channels stay in the provider's own order (like TiviMate); Live TV can re-sort by number or A–Z.
        live.trimToSize(); movies.trimToSize(); series.trimToSize()
        return Catalog(live, movies, series, System.currentTimeMillis())
    }

    /** Episodes for a series: fetched from Xtream (merging duplicate entries) or taken from M3U. */
    suspend fun episodes(item: CatalogItem, src: SourceConfig): List<Episode> {
        if (item.episodes.isNotEmpty() || item.seriesIds.isEmpty()) return item.episodes
        episodeCache[item.key]?.let { return it }
        // Called from Compose (main thread): parsing a big get_series_info must happen off it.
        return withContext(Dispatchers.IO) {
            val x = XtreamClient(src)
            val all = ArrayList<Episode>()
            for (id in item.seriesIds) {
                val info: JsonObject = runCatching { x.seriesInfo(id) }.getOrNull() ?: continue
                all += x.parseEpisodes(info)
            }
            // Merge duplicates of the same SxE coming from several provider entries.
            val merged = all.groupBy { it.season to it.number }.map { (_, copies) ->
                val best = copies.maxByOrNull { (if (it.still != null) 1 else 0) + (if (it.plot != null) 1 else 0) }!!
                best.copy(variants = copies.flatMap { it.variants }.distinctBy { it.url })
            }.sortedWith(compareBy({ it.season }, { it.number }))
            episodeCache[item.key] = merged
            merged
        }
    }

    private companion object {
        const val MAX_AGE_MS = 12 * 3600_000L
        const val BACKGROUND_REFRESH_DELAY_MS = 20_000L
    }
}
