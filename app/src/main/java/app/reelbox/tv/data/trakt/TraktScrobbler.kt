package app.reelbox.tv.data.trakt

import android.util.Log
import app.reelbox.tv.Graph
import app.reelbox.tv.data.AppState
import app.reelbox.tv.data.Kind
import app.reelbox.tv.data.WatchEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Scrobbles to Trakt without touching the player: it watches the watch history the player already
 * writes (every ~10 s while a movie/episode is open, and once when it closes) and turns that into
 * /scrobble/start, /pause and /stop calls.
 *  - a new title/episode starts saving progress → start
 *  - position stops moving between two saves → pause; moves again → start
 *  - no saves for a while (player closed) or another title starts → stop
 *    (Trakt marks it watched at 80 %+, otherwise keeps it as paused progress)
 */
internal object TraktScrobbler {
    private const val TAG = "Trakt"
    private const val CLOSED_AFTER_MS = 25_000L

    private class Playing(var entry: WatchEntry, var playing: Boolean, var seenAt: Long)

    private val lock = Mutex()
    private var prevProfile: String? = null
    private var prev: Map<String, WatchEntry>? = null
    private var current: Playing? = null
    /** History entries written by the Trakt pull (key → updatedAt): not real playback. */
    private val ignored = ConcurrentHashMap<String, Long>()
    private val outbox = Channel<Pair<String, JsonObject>>(64, BufferOverflow.DROP_OLDEST)

    fun start(scope: CoroutineScope) {
        scope.launch {
            for ((action, body) in outbox) {
                val r = TraktApi.authed("POST", "/scrobble/$action", body)
                // 409 = Trakt already has this scrobble; 404 = title unknown to Trakt. Both are fine to ignore.
                if (!r.ok && r.code != 409) Log.i(TAG, "scrobble $action: HTTP ${r.code}")
            }
        }
        scope.launch { Graph.store.state.collect { st -> lock.withLock { onState(st) } } }
        scope.launch {
            while (isActive) {
                delay(5_000)
                lock.withLock { tick() }
            }
        }
    }

    /** The profile Trakt follows: the last one picked on the TV (or the only/first one). */
    fun profileId(st: AppState): String? =
        st.lastProfileId?.takeIf { id -> st.profiles.any { it.id == id } } ?: st.profiles.firstOrNull()?.id

    /** Kids profiles never sync to the owner's Trakt account. */
    fun syncsProfile(st: AppState, id: String?): Boolean =
        id != null && st.profiles.firstOrNull { it.id == id }?.isKid != true

    fun ignore(key: String, updatedAt: Long) {
        if (updatedAt > System.currentTimeMillis() - 120_000) ignored[key] = updatedAt
    }

    /** Forget the current session (e.g. after disconnecting). */
    suspend fun reset() = lock.withLock { current = null; prev = null; prevProfile = null }

    private fun onState(st: AppState) {
        val s = st.settings
        if (s.traktAccessToken.isBlank() || s.traktClientId.isBlank()) {
            current = null; prev = null
            return
        }
        val pid = profileId(st)
        val hist = if (pid != null && syncsProfile(st, pid)) st.profileData[pid]?.history.orEmpty() else emptyMap()
        val old = prev
        if (old == null || pid != prevProfile) {
            prevProfile = pid
            prev = hist
            return
        }
        prev = hist
        if (old === hist) return
        val now = System.currentTimeMillis()
        for ((k, e) in hist) {
            val o = old[k]
            if (o === e || o == e) continue
            if (e.updatedAt < now - 60_000) continue
            if (ignored[k] == e.updatedAt) { ignored.remove(k); continue }
            onProgress(e, now)
        }
    }

    private fun onProgress(e: WatchEntry, now: Long) {
        val c = current
        if (c == null || c.entry.itemKey != e.itemKey || c.entry.episodeId != e.episodeId) {
            if (c != null) send("stop", c.entry)
            current = Playing(e, playing = true, seenAt = now)
            send("start", e)
            return
        }
        val moved = e.positionMs - c.entry.positionMs
        if (abs(moved) < 1_500) {
            if (c.playing) { c.playing = false; send("pause", e) }
        } else if (!c.playing) {
            c.playing = true
            send("start", e)
        }
        c.entry = e
        c.seenAt = now
    }

    private fun tick() {
        val c = current ?: return
        if (System.currentTimeMillis() - c.seenAt > CLOSED_AFTER_MS) {
            send("stop", c.entry)
            current = null
        }
    }

    private fun send(action: String, e: WatchEntry) {
        val body = runCatching { body(e) }.getOrNull() ?: return
        outbox.trySend(action to body)
    }

    /** Scrobble body: TMDB / IMDb ids when known, otherwise title + year. */
    private fun body(e: WatchEntry): JsonObject? {
        val item = Graph.library.catalog.byKey[e.itemKey] ?: return null
        if (item.kind == Kind.LIVE) return null
        val m = Graph.meta.get(item.key)
        val tmdb = m?.tmdbId ?: item.tmdbId
        val imdb = m?.imdbId
        val title = m?.title ?: item.title
        val year = Graph.library.year(item)
        val progress = (e.fraction * 10_000f).roundToInt() / 100.0
        val season = e.season
        val number = e.episode
        if (item.kind == Kind.SERIES && (season == null || number == null)) return null
        return buildJsonObject {
            putJsonObject(if (item.kind == Kind.SERIES) "show" else "movie") {
                put("title", title)
                if (year != null) put("year", year)
                putJsonObject("ids") {
                    if (tmdb != null) put("tmdb", tmdb)
                    if (imdb != null) put("imdb", imdb)
                }
            }
            if (item.kind == Kind.SERIES) putJsonObject("episode") {
                put("season", season)
                put("number", number)
            }
            put("progress", progress)
            put("app_version", "0.1.0")
        }
    }
}
