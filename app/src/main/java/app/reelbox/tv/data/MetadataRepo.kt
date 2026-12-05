package app.reelbox.tv.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ratings, artwork, cast and genres from TMDB (+ IMDb / Rotten Tomatoes via OMDb).
 * Keys are optional: without them the provider's own info is used.
 */

/** Bump when [Meta] gains fields that need a refetch from TMDB. 3 = spoken languages + IMDb votes. */
private const val META_SCHEMA = 3

class MetadataRepo(private val context: Context, private val store: UserStore) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val file = File(context.filesDir, "meta.json")
    private val cache = ConcurrentHashMap<String, Meta>()
    private val inFlight = ConcurrentHashMap<String, Job>()
    private val seasons = ConcurrentHashMap<String, Map<Int, EpisodeMeta>>()
    private val gate = Semaphore(4)
    @Volatile private var dirty = false
    @Volatile private var backgroundJob: Job? = null
    private val bumpPending = AtomicBoolean(false)
    private val mapSerializer = MapSerializer(String.serializer(), Meta.serializer())

    /**
     * Bumps when new metadata lands so the UI can recompose. Coalesced to at most one bump per
     * [BUMP_MS]: background enrichment adds ~15 titles a second, and recomposing every poster card
     * that often makes the whole UI stutter on a Fire TV Stick.
     */
    val version = MutableStateFlow(0)

    private val settings get() = store.state.value.settings
    val hasTmdb get() = settings.tmdbKey.isNotBlank()

    init {
        // Off the main thread (constructed from App.onCreate); decoded straight from the file.
        scope.launch {
            runCatching { if (file.exists()) cache.putAll(readCache()) }
            trimCache()
            version.update { it + 1 }
            while (isActive) {
                delay(60_000)
                trimCache()
                if (dirty) { dirty = false; save() }
            }
        }
    }

    /**
     * How many titles get their details (ratings, cast, plot…) kept in memory. Each one costs a few KB, and
     * a library of 100,000+ titles looked up in full fills a Fire TV Stick's memory: everything then crawls
     * (constant garbage collection) or the app is closed by the system. Scaled to the memory the device gives the app.
     */
    val limit: Int get() = LIMIT

    val size: Int get() = cache.size

    /** Over the limit: keep the most recently looked-up titles, drop the rest (they are looked up again when shown). */
    private fun trimCache() {
        if (cache.size <= limit + limit / 4) return
        val drop = cache.entries.sortedBy { it.value.fetchedAt }.take(cache.size - limit).map { it.key }
        drop.forEach { cache.remove(it) }
        dirty = true
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun readCache(): Map<String, Meta> =
        BufferedInputStream(FileInputStream(file), 1 shl 16).use { Net.json.decodeFromStream(mapSerializer, it) }

    @OptIn(ExperimentalSerializationApi::class)
    private fun save() = runCatching {
        val snapshot = HashMap(cache)
        DiskIo.writeAtomic(file) { out -> Net.json.encodeToStream(mapSerializer, snapshot, out) }
    }

    private fun bump() {
        if (bumpPending.compareAndSet(false, true)) scope.launch {
            delay(BUMP_MS)
            bumpPending.set(false)
            version.update { it + 1 }
        }
    }

    fun get(key: String): Meta? = cache[key]?.takeIf { !it.notFound }

    /** Not cached yet, or cached from TMDB in an older format (e.g. before streaming services were stored). */
    private fun needsFetch(key: String): Boolean {
        val m = cache[key] ?: return true
        return hasTmdb && !m.notFound && m.tmdbId != null && m.schema < META_SCHEMA
    }

    fun request(item: CatalogItem) {
        if (item.kind == Kind.LIVE || !needsFetch(item.key) || inFlight.containsKey(item.key)) return
        inFlight[item.key] = scope.launch {
            try { gate.withPermit { fetch(item)?.let { put(item.key, it) } } } finally { inFlight.remove(item.key) }
        }
    }

    suspend fun ensure(item: CatalogItem): Meta? {
        cache[item.key]?.let { return it.takeIf { m -> !m.notFound } }
        // Called from Compose: the TMDB JSON must be parsed off the main thread.
        val m = withContext(Dispatchers.IO) { runCatching { fetch(item) }.getOrNull() } ?: return null
        put(item.key, m)
        return get(item.key)
    }

    private fun put(key: String, m: Meta) {
        cache[key] = m
        dirty = true
        bump()
    }

    /** Slowly enrich the whole library so genres/ratings/sorting become accurate. */
    fun enrichAll(items: List<CatalogItem>) {
        backgroundJob?.cancel()
        if (!hasTmdb || !settings.enrichInBackground) return
        backgroundJob = scope.launch {
            for (it in items) {
                if (!isActive) break
                if (cache.size >= limit) break // enough for the rows; the rest is looked up when it is shown
                if (!needsFetch(it.key)) continue
                gate.withPermit { runCatching { fetch(it) }.getOrNull()?.let { m -> put(it.key, m) } }
                delay(200) // gentle on a Fire TV Stick (and well under TMDB's rate limit): this runs while the user browses
            }
        }
    }

    // ---------------- TMDB ----------------

    private fun tmdbUrl(path: String, query: String = ""): Pair<String, Map<String, String>> {
        val key = settings.tmdbKey.trim()
        val lang = "language=${settings.metadataLanguage}"
        return if (key.length > 40) {
            "https://api.themoviedb.org/3$path?$lang$query" to mapOf("Authorization" to "Bearer $key")
        } else {
            "https://api.themoviedb.org/3$path?api_key=$key&$lang$query" to emptyMap()
        }
    }

    private suspend fun tmdb(path: String, query: String = ""): JsonObject? {
        val (url, headers) = tmdbUrl(path, query)
        return getJson(url, headers).obj()
    }

    /** Download and parse on IO, whichever thread called (several callers are Compose effects). */
    private suspend fun getJson(url: String, headers: Map<String, String> = emptyMap()): JsonElement =
        withContext(Dispatchers.IO) { Net.getJson(url, headers) }

    private fun img(path: String?, size: String) = path?.let { "https://image.tmdb.org/t/p/$size$it" }

    private suspend fun fetch(item: CatalogItem): Meta? {
        if (!hasTmdb) return fetchFromProvider(item)
        val type = if (item.kind == Kind.SERIES) "tv" else "movie"
        val id = item.tmdbId ?: search(type, item.title, item.year)
            ?: return Meta(notFound = true, fetchedAt = System.currentTimeMillis())
        val credits = if (type == "tv") "aggregate_credits" else "credits"
        val d = tmdb("/$type/$id", "&append_to_response=$credits,external_ids,images,watch/providers&include_image_language=en,null")
            ?: return null
        // Which streaming services carry it: Canadian subscriptions first, then US; plus TV networks.
        val providerResults = d["watch/providers"].obj()?.get("results").obj()
        val region = providerResults?.get("CA").obj() ?: providerResults?.get("US").obj()
        val services = (
            (region?.get("flatrate").arr()?.mapNotNull { it.obj()?.str("provider_name") } ?: emptyList()) +
                (d["networks"].arr()?.mapNotNull { it.obj()?.str("name") } ?: emptyList())
            ).mapNotNull { Services.normalize(it) }.distinct()
        val genres = d["genres"].arr()?.mapNotNull { it.obj()?.str("name") } ?: emptyList()
        val c = d[credits].obj()
        val cast = c?.get("cast").arr()?.take(15)?.mapNotNull { e ->
            val o = e.obj() ?: return@mapNotNull null
            val role = o.str("character") ?: o["roles"].arr()?.firstOrNull()?.obj()?.str("character")
            PersonRef(o.int("id") ?: 0, o.str("name") ?: return@mapNotNull null, role, img(o.str("profile_path"), "w185"))
        } ?: emptyList()
        val directors = if (type == "tv") {
            d["created_by"].arr()?.mapNotNull { e -> e.obj()?.let { PersonRef(it.int("id") ?: 0, it.str("name") ?: "", "Creator", img(it.str("profile_path"), "w185")) } } ?: emptyList()
        } else {
            c?.get("crew").arr()?.mapNotNull { it.obj() }?.filter { it.str("job") == "Director" }
                ?.map { PersonRef(it.int("id") ?: 0, it.str("name") ?: "", "Director", img(it.str("profile_path"), "w185")) } ?: emptyList()
        }
        val imdbId = d.str("imdb_id") ?: d["external_ids"].obj()?.str("imdb_id")
        val logo = d["images"].obj()?.get("logos").arr()?.firstOrNull()?.obj()?.str("file_path")
        var meta = Meta(
            tmdbId = id, mediaType = type,
            title = d.str("title") ?: d.str("name"),
            overview = d.str("overview"),
            poster = img(d.str("poster_path"), "w342"),
            backdrop = img(d.str("backdrop_path"), "w1280"),
            logo = img(logo, "w500"),
            genres = genres,
            year = (d.str("release_date") ?: d.str("first_air_date"))?.take(4)?.toIntOrNull(),
            imdbId = imdbId,
            tmdb = d.dbl("vote_average")?.takeIf { it > 0 },
            tmdbVotes = d.int("vote_count") ?: 0,
            services = services,
            schema = META_SCHEMA,
            cast = cast, directors = directors,
            runtimeMin = d.int("runtime") ?: d["episode_run_time"].arr()?.firstOrNull()?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() },
            originalLanguage = d.str("original_language"),
            spokenLanguages = d["spoken_languages"].arr()?.mapNotNull { it.obj()?.str("iso_639_1") } ?: emptyList(),
            seasons = d.int("number_of_seasons"),
            fetchedAt = System.currentTimeMillis(),
        )
        if (imdbId != null && settings.omdbKey.isNotBlank()) {
            runCatching {
                val o = getJson("https://www.omdbapi.com/?apikey=${Net.enc(settings.omdbKey.trim())}&i=$imdbId").obj()
                if (o != null) {
                    val rt = o["Ratings"].arr()?.mapNotNull { it.obj() }
                        ?.firstOrNull { it.str("Source") == "Rotten Tomatoes" }?.str("Value")?.removeSuffix("%")?.toIntOrNull()
                    meta = meta.copy(
                        imdb = o.dbl("imdbRating"), rottenTomatoes = rt,
                        imdbVotes = o.str("imdbVotes")?.replace(",", "")?.toIntOrNull() ?: 0,
                    )
                }
            }
        }
        // A refetch (schema bump) must not lose IMDb / RT ratings when OMDb is over its daily limit.
        if (meta.imdb == null) cache[item.key]?.takeIf { it.imdbId != null && it.imdbId == imdbId && it.imdb != null }?.let { old ->
            meta = meta.copy(imdb = old.imdb, rottenTomatoes = meta.rottenTomatoes ?: old.rottenTomatoes, imdbVotes = old.imdbVotes)
        }
        return meta
    }

    private suspend fun search(type: String, title: String, year: Int?): Int? {
        val yq = when {
            year == null -> ""
            type == "tv" -> "&first_air_date_year=$year"
            else -> "&year=$year"
        }
        val res = tmdb("/search/$type", "&query=${Net.enc(title)}$yq")?.get("results").arr() ?: return null
        if (res.isEmpty() && year != null) return search(type, title, null)
        val want = Normalizer.simplify(title)
        val exact = res.mapNotNull { it.obj() }.firstOrNull {
            Normalizer.simplify(it.str("title") ?: it.str("name") ?: "") == want ||
                Normalizer.simplify(it.str("original_title") ?: it.str("original_name") ?: "") == want
        }
        return (exact ?: res.firstOrNull()?.obj())?.int("id")
    }

    /** Without a TMDB key: use the provider's own vod_info (plot, cast, director, genre). */
    private suspend fun fetchFromProvider(item: CatalogItem): Meta? {
        val src = store.state.value.source ?: return null
        if (src.type != SourceType.XTREAM || item.kind != Kind.MOVIE) return null
        val vodId = item.variants.firstNotNullOfOrNull { it.streamId } ?: return null
        val info = XtreamClient(src).vodInfo(vodId)["info"].obj() ?: return null
        val backdrop = info["backdrop_path"].arr()?.firstOrNull()?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
        return Meta(
            overview = info.str("plot") ?: info.str("description"),
            poster = info.str("movie_image") ?: info.str("cover_big"),
            backdrop = backdrop,
            genres = info.str("genre")?.split(',', '/')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
            tmdb = info.dbl("rating")?.takeIf { it > 0 },
            cast = info.str("cast")?.split(',')?.map { PersonRef(0, it.trim()) }?.filter { it.name.isNotEmpty() }?.take(12) ?: emptyList(),
            directors = info.str("director")?.split(',')?.map { PersonRef(0, it.trim(), "Director") }?.filter { it.name.isNotEmpty() } ?: emptyList(),
            runtimeMin = info.int("duration_secs")?.div(60),
            year = info.str("releasedate")?.take(4)?.toIntOrNull(),
            fetchedAt = System.currentTimeMillis(),
        )
    }

    /** Per-episode name, still, overview and ratings (TMDB, plus IMDb via OMDb). */
    suspend fun season(meta: Meta?, season: Int): Map<Int, EpisodeMeta> {
        val id = meta?.tmdbId ?: return emptyMap()
        if (!hasTmdb || meta.mediaType != "tv") return emptyMap()
        val k = "$id/$season"
        seasons[k]?.let { return it }
        val d = runCatching { tmdb("/tv/$id/season/$season") }.getOrNull() ?: return emptyMap()
        val imdbRatings = HashMap<Int, Double>()
        if (meta.imdbId != null && settings.omdbKey.isNotBlank()) runCatching {
            getJson("https://www.omdbapi.com/?apikey=${Net.enc(settings.omdbKey.trim())}&i=${meta.imdbId}&Season=$season")
                .obj()?.get("Episodes").arr()?.mapNotNull { it.obj() }?.forEach { e ->
                    val n = e.int("Episode"); val r = e.dbl("imdbRating")
                    if (n != null && r != null) imdbRatings[n] = r
                }
        }
        val map = d["episodes"].arr()?.mapNotNull { it.obj() }?.associate { e ->
            val n = e.int("episode_number") ?: 0
            n to EpisodeMeta(e.str("name"), e.str("overview"), img(e.str("still_path"), "w300"), e.dbl("vote_average")?.takeIf { it > 0 }, imdbRatings[n])
        } ?: emptyMap()
        seasons[k] = map
        return map
    }

    suspend fun person(id: Int): PersonDetails? {
        if (!hasTmdb || id <= 0) return null
        val d = runCatching { tmdb("/person/$id", "&append_to_response=combined_credits") }.getOrNull() ?: return null
        val cc = d["combined_credits"].obj()
        val credits = (cc?.get("cast").arr().orEmpty() + cc?.get("crew").arr().orEmpty()).mapNotNull { it.obj() }.mapNotNull { o ->
            val mt = o.str("media_type") ?: return@mapNotNull null
            Credit(
                o.int("id") ?: return@mapNotNull null, mt,
                o.str("title") ?: o.str("name") ?: return@mapNotNull null,
                (o.str("release_date") ?: o.str("first_air_date"))?.take(4)?.toIntOrNull(),
                o.str("character") ?: o.str("job"),
            )
        }
        return PersonDetails(id, d.str("name") ?: "", d.str("biography"), img(d.str("profile_path"), "h632"), credits)
    }

    /** TMDB trending today; matched against the playlist for the "Top 10 today" row. */
    suspend fun trendingToday(): List<Credit> {
        if (!hasTmdb) return emptyList()
        return runCatching {
            tmdb("/trending/all/day")?.get("results").arr()?.mapNotNull { it.obj() }?.mapNotNull { o ->
                Credit(
                    o.int("id") ?: return@mapNotNull null,
                    o.str("media_type") ?: return@mapNotNull null,
                    o.str("title") ?: o.str("name") ?: return@mapNotNull null,
                    (o.str("release_date") ?: o.str("first_air_date"))?.take(4)?.toIntOrNull(),
                    null,
                )
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    /** All cached metadata; used for person matching and searching by actor. */
    fun all(): Map<String, Meta> = cache

    private companion object {
        const val BUMP_MS = 700L
        val LIMIT: Int = ((Runtime.getRuntime().maxMemory() / (1024 * 1024)) * 25).toInt().coerceIn(3_000, 20_000)
    }
}

