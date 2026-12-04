package app.reelbox.tv.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

sealed interface LoadState {
    data object Idle : LoadState
    data class Loading(val step: String) : LoadState
    data object Ready : LoadState
    data class Failed(val message: String) : LoadState
}

/**
 * Loads a playlist, cleans names, merges duplicates into one title with several
 * quality variants, and classifies genres. Cached on disk for 12 h.
 */
class CatalogRepository(private val context: Context) {

    val catalog = MutableStateFlow(Catalog())
    val state = MutableStateFlow<LoadState>(LoadState.Idle)
    private val episodeCache = ConcurrentHashMap<String, List<Episode>>()

    private fun cacheFile(src: SourceConfig) =
        File(context.filesDir, "catalog_${(src.url + src.username).hashCode().toUInt()}.json")

    suspend fun load(src: SourceConfig, settings: AppSettings, force: Boolean = false) = withContext(Dispatchers.IO) {
        try {
            val file = cacheFile(src)
            if (!force && file.exists() && System.currentTimeMillis() - file.lastModified() < 12 * 3600_000L) {
                state.value = LoadState.Loading("Opening library…")
                runCatching { Net.json.decodeFromString(Catalog.serializer(), file.readText()) }.getOrNull()?.let {
                    catalog.value = it
                    state.value = LoadState.Ready
                    return@withContext
                }
            }
            val raw = when (src.type) {
                SourceType.XTREAM -> loadXtream(src, settings)
                SourceType.M3U -> loadM3u(src)
            }
            state.value = LoadState.Loading("Merging duplicates and sorting genres…")
            val built = build(raw)
            catalog.value = built
            episodeCache.clear()
            runCatching { file.writeText(Net.json.encodeToString(Catalog.serializer(), built)) }
            state.value = LoadState.Ready
        } catch (t: Throwable) {
            state.value = LoadState.Failed(t.message ?: t.javaClass.simpleName)
        }
    }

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

    private suspend fun loadXtream(src: SourceConfig, settings: AppSettings): List<Raw> {
        val x = XtreamClient(src)
        state.value = LoadState.Loading("Signing in…")
        x.authenticate()
        val out = ArrayList<Raw>()

        state.value = LoadState.Loading("Loading live channels…")
        val liveCats = x.categories("live")
        x.list("get_live_streams").forEach { o ->
            val id = o.int("stream_id") ?: return@forEach
            out += Raw(
                Kind.LIVE, o.str("name") ?: return@forEach, liveCats[o.str("category_id")] ?: "",
                x.liveUrl(id, settings.liveFormat), poster = o.str("stream_icon"),
                added = o.long("added") ?: 0, streamId = id, epgId = o.str("epg_channel_id"),
                archiveDays = if (o.int("tv_archive") == 1) o.int("tv_archive_duration") ?: 0 else 0,
                number = o.int("num"),
            )
        }

        state.value = LoadState.Loading("Loading movies…")
        val vodCats = x.categories("vod")
        x.list("get_vod_streams").forEach { o ->
            val id = o.int("stream_id") ?: return@forEach
            out += Raw(
                Kind.MOVIE, o.str("name") ?: return@forEach, vodCats[o.str("category_id")] ?: "",
                x.movieUrl(id, o.str("container_extension")), poster = o.str("stream_icon"),
                genres = splitList(o.str("genre")), rating = o.dbl("rating")?.takeIf { it > 0 },
                tmdbId = (o.int("tmdb") ?: o.int("tmdb_id"))?.takeIf { it > 0 },
                year = o.int("year")?.takeIf { it in 1900..2100 },
                added = o.long("added") ?: 0, streamId = id, plot = o.str("plot"),
            )
        }

        state.value = LoadState.Loading("Loading series…")
        val serCats = x.categories("series")
        x.list("get_series").forEach { o ->
            val id = o.int("series_id") ?: return@forEach
            val backdrop = when (val b = o["backdrop_path"]) {
                is kotlinx.serialization.json.JsonArray -> (b.firstOrNull() as? kotlinx.serialization.json.JsonPrimitive)?.content
                else -> o.str("backdrop_path")
            }
            out += Raw(
                Kind.SERIES, o.str("name") ?: return@forEach, serCats[o.str("category_id")] ?: "", "",
                poster = o.str("cover"), backdrop = backdrop, plot = o.str("plot"),
                genres = splitList(o.str("genre")), rating = o.dbl("rating")?.takeIf { it > 0 },
                tmdbId = (o.int("tmdb") ?: o.int("tmdb_id"))?.takeIf { it > 0 },
                year = (o.str("releaseDate") ?: o.str("release_date"))?.take(4)?.toIntOrNull(),
                added = o.long("last_modified") ?: 0, seriesId = id,
                cast = splitList(o.str("cast")).take(10), director = o.str("director"),
            )
        }
        return out
    }

    private fun splitList(s: String?): List<String> =
        s?.split(',', '/', '|')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()

    private fun loadM3u(src: SourceConfig): List<Raw> {
        state.value = LoadState.Loading("Downloading playlist…")
        val out = ArrayList<Raw>()
        Net.open(src.url).use { resp ->
            val reader = resp.body!!.charStream().buffered(1 shl 16)
            var n = 0
            M3uParser.parse(reader) { e ->
                if (++n % 5000 == 0) state.value = LoadState.Loading("Reading playlist… $n entries")
                val kind = M3uParser.kindOf(e)
                out += Raw(
                    kind, e.name, e.group, e.url, poster = e.attrs["tvg-logo"],
                    epgId = e.attrs["tvg-id"]?.takeIf { it.isNotBlank() },
                    number = e.attrs["tvg-chno"]?.toIntOrNull(),
                    archiveDays = e.attrs["catchup-days"]?.toIntOrNull() ?: 0,
                )
            }
        }
        return out
    }

    private fun build(raw: List<Raw>): Catalog {
        val groups = LinkedHashMap<String, MutableList<Pair<Raw, Normalizer.Parsed>>>()
        val episodeGroups = LinkedHashMap<String, MutableList<Pair<Raw, Normalizer.Parsed>>>()

        for (r in raw) {
            val p = Normalizer.parse(r.name)
            val year = p.year ?: r.year
            // M3U series: one line per episode → group under the show.
            if (r.kind == Kind.SERIES && r.seriesId == null && p.season != null) {
                episodeGroups.getOrPut(Normalizer.key(Kind.SERIES, p.title, year)) { ArrayList() } += r to p.copy(year = year)
                continue
            }
            groups.getOrPut(Normalizer.key(r.kind, p.title, year)) { ArrayList() } += r to p.copy(year = year)
        }

        // A copy with no year joins the group that has one ("Dune" + "Dune (2021)").
        val yearless = groups.keys.filter { it.endsWith(":") && !it.startsWith("live:") }
        for (k in yearless) {
            val stem = k.dropLast(1)
            val match = groups.keys.filter { it != k && it.startsWith("$stem:") }
            if (match.size == 1) groups[match[0]]!!.addAll(groups.remove(k)!!)
        }

        val live = ArrayList<CatalogItem>()
        val movies = ArrayList<CatalogItem>()
        val series = ArrayList<CatalogItem>()

        for ((key, list) in groups) {
            val first = list.first()
            val (r0, p0) = first
            val variants = list.map { (r, p) ->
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

        // Build M3U series from their episode lines.
        var order = 0L
        for ((key, list) in episodeGroups) {
            val (r0, p0) = list.first()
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

        live.sortWith(compareBy<CatalogItem>({ it.number ?: Int.MAX_VALUE }, { it.title.lowercase() }))
        return Catalog(live, movies, series, System.currentTimeMillis())
    }

    /** Episodes for a series: fetched from Xtream (merging duplicate entries) or taken from M3U. */
    suspend fun episodes(item: CatalogItem, src: SourceConfig): List<Episode> {
        if (item.episodes.isNotEmpty() || item.seriesIds.isEmpty()) return item.episodes
        episodeCache[item.key]?.let { return it }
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
        return merged
    }
}
