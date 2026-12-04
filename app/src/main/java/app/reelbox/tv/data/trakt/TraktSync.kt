package app.reelbox.tv.data.trakt

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import app.reelbox.tv.Graph
import app.reelbox.tv.data.AppSettings
import app.reelbox.tv.data.Catalog
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.Episode
import app.reelbox.tv.data.Kind
import app.reelbox.tv.data.LoadState
import app.reelbox.tv.data.Normalizer
import app.reelbox.tv.data.WatchEntry
import app.reelbox.tv.data.arr
import app.reelbox.tv.data.dbl
import app.reelbox.tv.data.int
import app.reelbox.tv.data.obj
import app.reelbox.tv.data.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Trakt sync: device-code sign-in, and a pull every 6 hours (and at start) of
 *  - playback progress → Continue watching
 *  - watchlist → My list (only titles newly added on Trakt, so removing one here sticks)
 *  - watched movies / episodes → marked watched
 * for the profile Trakt follows ([TraktScrobbler.profileId]). Matches by TMDB / IMDb id, then by
 * normalized title + year. Everything runs on IO; failures are logged and otherwise silent.
 * Scrobbling lives in [TraktScrobbler].
 */
object TraktSync {
    private const val TAG = "Trakt"
    private const val SYNC_EVERY_MS = 6 * 3600_000L
    private const val DAY_MS = 24 * 3600_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncLock = Mutex()
    private var prefs: SharedPreferences? = null
    @Volatile private var connectJob: Job? = null

    /** What the Settings screen shows while connecting / syncing. */
    data class Ui(
        val userCode: String? = null,
        val verifyUrl: String? = null,
        val message: String = "",
        val busy: Boolean = false,
    )

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui

    private val settings: AppSettings get() = Graph.store.state.value.settings

    val connected: Boolean get() = settings.let { it.traktAccessToken.isNotBlank() && it.traktClientId.isNotBlank() }

    /** Call once from Application.onCreate (after Graph is set up). */
    fun start(app: Application) {
        prefs = app.getSharedPreferences("trakt", Context.MODE_PRIVATE)
        TraktScrobbler.start(scope)
        scope.launch {
            Graph.catalog.state.first { it is LoadState.Ready }
            delay(8_000) // let the home screen and artwork settle first on a weak stick
            while (isActive) {
                if (connected) runSync(manual = false)
                delay(SYNC_EVERY_MS)
            }
        }
    }

    internal fun note(message: String) { _ui.value = Ui(message = message) }

    // ---------------- sign-in (device code) ----------------

    fun connect() {
        val s = settings
        val id = s.traktClientId.trim()
        val secret = s.traktClientSecret.trim()
        if (id.isEmpty() || secret.isEmpty()) {
            note("Enter your Client ID and Client Secret first.")
            return
        }
        connectJob?.cancel()
        connectJob = scope.launch {
            _ui.value = Ui(message = "Asking Trakt for a code…", busy = true)
            val r = runCatching { TraktApi.call("POST", "/oauth/device/code", buildJsonObject { put("client_id", id) }) }
                .onFailure { Log.w(TAG, "device code failed: ${it.message}") }.getOrNull()
            val o = r?.body.obj()
            val device = o?.str("device_code")
            val userCode = o?.str("user_code")
            if (r == null || !r.ok || o == null || device == null || userCode == null) {
                note(
                    when {
                        r == null -> "Couldn't reach Trakt. Check the internet connection."
                        r.code == 401 || r.code == 403 -> "Trakt didn't accept this Client ID."
                        else -> "Trakt said no (HTTP ${r.code}). Check the Client ID."
                    },
                )
                return@launch
            }
            val url = o.str("verification_url") ?: "https://trakt.tv/activate"
            var interval = (o.int("interval") ?: 5).coerceIn(1, 60)
            val deadline = SystemClock.elapsedRealtime() + (o.int("expires_in") ?: 600) * 1000L
            _ui.value = Ui(userCode, url, "Waiting for you to approve GoldTv on Trakt…", busy = true)
            while (isActive && SystemClock.elapsedRealtime() < deadline) {
                delay(interval * 1000L)
                val t = runCatching {
                    TraktApi.call(
                        "POST", "/oauth/device/token",
                        buildJsonObject { put("code", device); put("client_id", id); put("client_secret", secret) },
                    )
                }.getOrNull() ?: continue
                when (t.code) {
                    200 -> {
                        val tokens = t.body.obj()
                        if (tokens == null || !TraktApi.saveTokens(tokens)) {
                            note("Trakt sent an unexpected answer. Press Connect to try again.")
                            return@launch
                        }
                        fetchUser()
                        note("Connected. Syncing…")
                        runSync(manual = true)
                        return@launch
                    }
                    400 -> Unit // still waiting for the user
                    429 -> interval++
                    418 -> { note("Access was denied on Trakt. Press Connect to try again."); return@launch }
                    401, 403 -> { note("Trakt didn't accept the Client Secret."); return@launch }
                    404, 409, 410 -> { note("That code expired. Press Connect to get a new one."); return@launch }
                    else -> Unit // temporary server trouble: keep polling until the code expires
                }
            }
            if (isActive) note("That code expired. Press Connect to get a new one.")
        }
    }

    fun cancelConnect() {
        connectJob?.cancel()
        connectJob = null
        note("")
    }

    fun disconnect() {
        connectJob?.cancel()
        connectJob = null
        val token = settings.traktAccessToken
        Graph.store.updateSettings {
            it.copy(traktAccessToken = "", traktRefreshToken = "", traktExpiresAt = 0, traktUser = "")
        }
        prefs?.edit()?.remove(KEY_WATCHLIST_SEEN)?.apply()
        note("Disconnected from Trakt.")
        scope.launch {
            TraktScrobbler.reset()
            if (token.isNotBlank()) TraktApi.revoke(token)
        }
    }

    private suspend fun fetchUser() {
        val r = TraktApi.authed("GET", "/users/settings")
        val user = r.body.obj()?.get("user").obj()
        val name = user?.str("username") ?: user?.str("name") ?: return
        Graph.store.updateSettings { it.copy(traktUser = name) }
    }

    // ---------------- pull ----------------

    fun syncNow() {
        if (!connected) { note("Connect Trakt first."); return }
        scope.launch { runSync(manual = true) }
    }

    private suspend fun runSync(manual: Boolean) {
        if (!syncLock.tryLock()) return
        try {
            if (manual) _ui.value = Ui(message = "Syncing with Trakt…", busy = true)
            if (settings.traktUser.isBlank()) runCatching { fetchUser() }
            val result = try {
                pull()
            } catch (e: Exception) {
                Log.w(TAG, "sync failed: ${e.message}")
                "Sync failed. Will try again later."
            }
            // Don't overwrite a sign-in in progress (user code on screen).
            if (manual || _ui.value.userCode == null) note(result)
        } finally {
            syncLock.unlock()
        }
    }

    private fun parseTime(s: String?): Long? {
        if (s == null || s.length < 19) return null
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                .parse(s.substring(0, 19))?.time
        }.getOrNull()
    }

    /** Finds Trakt movies/shows in the playlist: TMDB id, IMDb id, then normalized title + year. */
    private class Matcher(private val c: Catalog) {
        private val byTmdb = HashMap<String, CatalogItem>()
        private val byImdb = HashMap<String, CatalogItem>()

        init {
            for (list in arrayOf(c.movies, c.series)) for (item in list) {
                val m = Graph.meta.get(item.key)
                val type = if (item.kind == Kind.SERIES) "tv" else "movie"
                val tmdb = m?.tmdbId ?: item.tmdbId
                if (tmdb != null) byTmdb.getOrPut("$type:$tmdb") { item }
                val imdb = m?.imdbId
                if (imdb != null) byImdb.getOrPut(imdb) { item }
            }
        }

        fun find(kind: Kind, o: JsonObject?): CatalogItem? {
            if (o == null) return null
            val ids = o["ids"].obj()
            val type = if (kind == Kind.SERIES) "tv" else "movie"
            ids?.int("tmdb")?.let { id -> byTmdb["$type:$id"]?.let { return it } }
            ids?.str("imdb")?.let { id -> byImdb[id]?.takeIf { it.kind == kind }?.let { return it } }
            val title = o.str("title") ?: return null
            val year = o.int("year")
            return c.byKey[Normalizer.key(kind, title, year)] ?: c.byKey[Normalizer.key(kind, title, null)]
        }
    }

    private data class EpisodeWatch(val season: Int, val number: Int, val at: Long)

    private suspend fun pull(): String {
        val st = Graph.store.state.value
        val pid = TraktScrobbler.profileId(st)
        if (pid == null || !TraktScrobbler.syncsProfile(st, pid)) return "Not synced: the current profile is a kids profile."
        val catalog = Graph.library.catalog
        if (catalog.isEmpty) return "Playlist not loaded yet. Will sync later."
        val match = Matcher(catalog)
        val src = st.source

        // Episode lists (Xtream fetches them on demand; cap the number of network fetches per sync).
        val episodeCache = HashMap<String, List<Episode>>()
        var fetchBudget = 30
        suspend fun episodesOf(item: CatalogItem): List<Episode> {
            episodeCache[item.key]?.let { return it }
            val needsFetch = item.episodes.isEmpty() && item.seriesIds.isNotEmpty()
            if (needsFetch && (src == null || fetchBudget <= 0)) return item.episodes
            if (needsFetch) fetchBudget--
            val eps = if (src == null) item.episodes else runCatching { Graph.catalog.episodes(item, src) }.getOrDefault(item.episodes)
            episodeCache[item.key] = eps
            return eps
        }

        // ---- playback progress → Continue watching ----
        val progress = HashMap<String, WatchEntry>()
        val playback = TraktApi.authed("GET", "/sync/playback?extended=full&limit=100")
        if (playback.code == 401) return "Trakt sign-in expired. Press Connect to sign in again."
        playback.body.arr()?.forEach { el ->
            val o = el.obj() ?: return@forEach
            val pct = o.dbl("progress") ?: return@forEach
            val at = parseTime(o.str("paused_at")) ?: return@forEach
            val entry = when (o.str("type")) {
                "movie" -> {
                    val m = o["movie"].obj()
                    val item = match.find(Kind.MOVIE, m) ?: return@forEach
                    val dur = (m?.int("runtime") ?: Graph.meta.get(item.key)?.runtimeMin ?: 110) * 60_000L
                    WatchEntry(item.key, (dur * pct / 100).toLong(), dur, at)
                }
                "episode" -> {
                    val ep = o["episode"].obj() ?: return@forEach
                    val item = match.find(Kind.SERIES, o["show"].obj()) ?: return@forEach
                    val season = ep.int("season") ?: return@forEach
                    val number = ep.int("number") ?: return@forEach
                    val dur = (ep.int("runtime") ?: Graph.meta.get(item.key)?.runtimeMin ?: 45) * 60_000L
                    val epId = episodesOf(item).firstOrNull { it.season == season && it.number == number }?.id
                    WatchEntry(item.key, (dur * pct / 100).toLong(), dur, at, epId, season, number)
                }
                else -> return@forEach
            }
            val had = progress[entry.itemKey]
            if (had == null || had.updatedAt < entry.updatedAt) progress[entry.itemKey] = entry
        }

        // ---- watchlist → My list (only titles not seen on the watchlist before) ----
        val favAdds = HashSet<String>()
        val seenBefore = prefs?.getStringSet(KEY_WATCHLIST_SEEN, null).orEmpty()
        val seenNow = HashSet<String>()
        val watchlist = TraktApi.authed("GET", "/sync/watchlist?page=1&limit=1000")
        val watchlistOk = watchlist.ok && watchlist.body.arr() != null
        watchlist.body.arr()?.forEach { el ->
            val o = el.obj() ?: return@forEach
            val type = o.str("type") ?: return@forEach
            val kind = when (type) { "movie" -> Kind.MOVIE; "show" -> Kind.SERIES; else -> return@forEach }
            val media = o[type].obj() ?: return@forEach
            val traktId = media["ids"].obj()?.int("trakt") ?: return@forEach
            val id = "$type:$traktId"
            if (id in seenBefore) { seenNow += id; return@forEach }
            val item = match.find(kind, media) ?: return@forEach // not in the playlist (yet): try again next time
            favAdds += item.key
            seenNow += id
        }

        // ---- watched movies ----
        val watchedMovies = ArrayList<Pair<CatalogItem, Long>>()
        TraktApi.authed("GET", "/sync/watched/movies").body.arr()?.forEach { el ->
            val o = el.obj() ?: return@forEach
            val item = match.find(Kind.MOVIE, o["movie"].obj()) ?: return@forEach
            watchedMovies += item to (parseTime(o.str("last_watched_at")) ?: 0L)
        }
        watchedMovies.sortByDescending { it.second }
        val movieMarks = watchedMovies.take(1500)

        // ---- watched episodes ----
        val epDone = HashMap<String, Float>()
        val showNext = ArrayList<WatchEntry>()
        val shows = TraktApi.authed("GET", "/sync/watched/shows").body.arr()
            ?.mapNotNull { el -> el.obj()?.let { o -> o to (parseTime(o.str("last_watched_at")) ?: 0L) } }
            ?.sortedByDescending { it.second }.orEmpty()
        var showsDone = 0
        for ((o, lastAt) in shows) {
            if (showsDone >= 60) break
            val item = match.find(Kind.SERIES, o["show"].obj()) ?: continue
            val watched = ArrayList<EpisodeWatch>()
            o["seasons"].arr()?.forEach { s ->
                val so = s.obj() ?: return@forEach
                val season = so.int("number") ?: return@forEach
                so["episodes"].arr()?.forEach { e ->
                    val eo = e.obj() ?: return@forEach
                    val n = eo.int("number") ?: return@forEach
                    if ((eo.int("plays") ?: 1) > 0) watched += EpisodeWatch(season, n, parseTime(eo.str("last_watched_at")) ?: lastAt)
                }
            }
            if (watched.isEmpty()) continue
            showsDone++
            val eps = episodesOf(item)
            if (eps.isEmpty()) continue
            val byNumber = eps.associateBy { it.season to it.number }
            for (w in watched) byNumber[w.season to w.number]?.let { epDone[it.id] = 1f }
            // Recently watched shows: remember the last episode so the show offers the next one.
            val last = watched.maxWithOrNull(compareBy<EpisodeWatch>({ it.at }, { it.season }, { it.number })) ?: continue
            val lastEp = byNumber[last.season to last.number] ?: continue
            if (System.currentTimeMillis() - last.at < 45 * DAY_MS) {
                showNext += WatchEntry(item.key, 1, 1, last.at, lastEp.id, last.season, last.number)
            }
        }

        // ---- apply in one store update ----
        var resumed = 0
        var marked = 0
        Graph.store.updateProfile(pid) { d ->
            val h = d.history.toMutableMap()
            resumed = 0
            marked = 0
            for (e in progress.values) {
                val local = h[e.itemKey]
                if (local == null || local.updatedAt < e.updatedAt) { h[e.itemKey] = e; resumed++ }
            }
            for ((item, at) in movieMarks) {
                val local = h[item.key]
                if (local != null && (local.fraction >= 0.92f || local.updatedAt >= at)) continue
                val dur = local?.durationMs?.takeIf { it > 0 }
                    ?: ((Graph.meta.get(item.key)?.runtimeMin ?: 0) * 60_000L).coerceAtLeast(1L)
                h[item.key] = WatchEntry(item.key, dur, dur, at)
                marked++
            }
            for (e in showNext) {
                val local = h[e.itemKey]
                if (local == null || local.updatedAt < e.updatedAt) h[e.itemKey] = e
            }
            val epMap = d.episodeProgress.toMutableMap()
            for ((id, f) in epDone) if ((epMap[id] ?: 0f) < 0.92f) { epMap[id] = f; marked++ }
            d.copy(history = h, episodeProgress = epMap, favorites = d.favorites + favAdds)
        }
        (progress.values + showNext).forEach { TraktScrobbler.ignore(it.itemKey, it.updatedAt) }
        if (watchlistOk) prefs?.edit()?.putStringSet(KEY_WATCHLIST_SEEN, seenNow)?.apply()

        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(java.util.Date())
        return "Synced at $time · $resumed in progress · ${favAdds.size} added to My list · $marked marked watched"
    }

    private const val KEY_WATCHLIST_SEEN = "watchlist_seen"
}
