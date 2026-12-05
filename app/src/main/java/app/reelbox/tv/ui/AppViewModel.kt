package app.reelbox.tv.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.reelbox.tv.Graph
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.Credit
import app.reelbox.tv.data.Episode
import app.reelbox.tv.data.Kind
import app.reelbox.tv.data.LoadState
import app.reelbox.tv.data.Profile
import app.reelbox.tv.data.Programme
import app.reelbox.tv.data.Recording
import app.reelbox.tv.data.SourceConfig
import app.reelbox.tv.data.SourceType
import app.reelbox.tv.data.StreamVariant
import app.reelbox.tv.data.XtreamClient
import app.reelbox.tv.net.VpnGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Screen {
    data object Setup : Screen
    data object Profiles : Screen
    data object Main : Screen
    data class Movie(val key: String) : Screen
    data class Series(val key: String) : Screen
    data class Person(val id: Int, val name: String) : Screen
    data class Player(val req: PlayRequest) : Screen
    data object MultiView : Screen
}

enum class Tab(val label: String) {
    HOME("Home"), SEARCH("Search"), MOVIES("Movies"), SERIES("Series"), LIVE("Live TV"),
    GUIDE("TV Guide"), RECORDINGS("Recordings"), SETTINGS("Settings"),
}

data class PlayRequest(
    val itemKey: String,
    val title: String,
    val subtitle: String? = null,
    val variants: List<StreamVariant>,
    val startMs: Long = 0,
    val isLive: Boolean = false,
    /** Series key, used for skip marks and audio/subtitle memory. */
    val showKey: String? = null,
    val episodes: List<Episode> = emptyList(),
    val episodeIndex: Int = -1,
    /** For live: the channel list we can zap through with up/down. */
    val zapList: List<String> = emptyList(),
    val isCatchup: Boolean = false,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Graph.store
    private val lib = Graph.library

    val stack = mutableStateListOf<Screen>()
    var profile by mutableStateOf<Profile?>(null)
        private set
    var tab by mutableStateOf(Tab.HOME)
    var trending by mutableStateOf<List<Credit>>(emptyList())
        private set
    var toast by mutableStateOf<String?>(null)

    val current: Screen get() = stack.lastOrNull() ?: Screen.Setup

    init {
        val s = store.state.value
        if (s.sources.isEmpty()) {
            stack += Screen.Setup
        } else {
            val only = s.profiles.singleOrNull()
            if (only != null && only.pin.isNullOrEmpty()) { profile = only; stack += Screen.Main } else stack += Screen.Profiles
            refresh(false)
        }
    }

    /** After a backup was restored on a fresh install: leave the Setup screen and load the playlist. */
    fun restored() {
        val s = store.state.value
        if (s.sources.isEmpty()) return
        val only = s.profiles.singleOrNull()
        if (only != null && only.pin.isNullOrEmpty()) { profile = only; reset(Screen.Main) } else reset(Screen.Profiles)
        refresh(false)
        say("Your GoldTv setup was restored from the backup")
    }

    /** Every screen change goes through here, so playback started from any screen is VPN-gated. */
    fun push(s: Screen) {
        if (!vpnAllows(s)) return
        stack += s
    }

    // ---------------- "Only play when VPN is on" ----------------

    /** True for screens that stream from the provider (local recordings play without a VPN). */
    private fun streamsFromNetwork(s: Screen): Boolean = when (s) {
        is Screen.Player -> s.req.variants.any { VpnGate.isNetworkUrl(it.url) }
        Screen.MultiView -> true
        else -> false
    }

    /** Checks the require-VPN setting; tells the user why when playback is refused. */
    private fun vpnAllows(s: Screen): Boolean {
        if (!streamsFromNetwork(s) || VpnGate.canPlay()) return true
        say(VpnGate.BLOCKED_MESSAGE)
        return false
    }

    /**
     * True while "Only play when VPN is on" is switched on and the VPN is down. The player can
     * collect this to stop when the VPN drops mid-stream (it's [VpnGate.blocked]).
     */
    val vpnBlocked: StateFlow<Boolean> get() = VpnGate.blocked

    fun pop(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }
    fun reset(s: Screen) { stack.clear(); stack += s }

    fun say(msg: String) { toast = msg }

    // ---------------- playlists ----------------

    fun addSource(cfg: SourceConfig, tmdb: String = "", omdb: String = "") {
        val fixed = if (cfg.type == SourceType.M3U) XtreamClient.fromGetPhp(cfg.url)?.copy(name = cfg.name, epgUrl = cfg.epgUrl) ?: cfg else cfg
        store.update { st ->
            val list = st.sources + fixed
            st.copy(
                sources = list, activeSource = list.lastIndex,
                settings = st.settings.copy(
                    tmdbKey = tmdb.ifBlank { st.settings.tmdbKey },
                    omdbKey = omdb.ifBlank { st.settings.omdbKey },
                ),
            )
        }
        refresh(true)
        reset(Screen.Profiles)
    }

    fun refresh(force: Boolean) {
        val src = store.state.value.source ?: return
        viewModelScope.launch {
            Graph.catalog.load(src, store.state.value.settings, force)
            if (Graph.catalog.state.value is LoadState.Ready) {
                val c = Graph.catalog.catalog.value
                // Sorting 50k+ titles takes a noticeable moment on a Fire TV Stick: keep it off the main thread.
                val newestFirst = withContext(Dispatchers.Default) {
                    // Only the newest titles are looked up in the background (see MetadataRepo.limit): two thirds movies, one third series.
                    val n = Graph.meta.limit
                    c.movies.sortedByDescending { it.added }.take(n * 2 / 3) + c.series.sortedByDescending { it.added }.take(n / 3)
                }
                Graph.meta.enrichAll(newestFirst)
                launch { trending = Graph.meta.trendingToday() }
                launch {
                    val url = src.epgUrl.ifBlank { if (src.type == SourceType.XTREAM) XtreamClient(src).xmltvUrl() else "" }
                    Graph.epg.load(url, c.live, force)
                }
            }
        }
    }

    suspend fun awaitReady() = Graph.catalog.state.first { it is LoadState.Ready || it is LoadState.Failed }

    // ---------------- profiles ----------------

    fun selectProfile(p: Profile) {
        profile = p
        store.update { it.copy(lastProfileId = p.id) }
        tab = Tab.HOME
        reset(Screen.Main)
    }

    fun toggleFavorite(key: String) {
        val p = profile ?: return
        store.updateProfile(p.id) { d -> d.copy(favorites = if (key in d.favorites) d.favorites - key else d.favorites + key) }
    }

    fun isFavorite(key: String): Boolean = profile?.let { key in store.data(it.id).favorites } == true

    // ---------------- navigation to content ----------------

    fun open(item: CatalogItem) = when (item.kind) {
        Kind.MOVIE -> push(Screen.Movie(item.key))
        Kind.SERIES -> push(Screen.Series(item.key))
        Kind.LIVE -> playLive(item)
    }

    /** Best variant first, never above the max-quality setting unless nothing else exists. */
    fun ordered(variants: List<StreamVariant>): List<StreamVariant> {
        val max = store.state.value.settings.maxQuality.rank
        val (ok, over) = variants.sortedByDescending { it.quality.rank }.partition { it.quality.rank <= max }
        return ok + over.sortedBy { it.quality.rank }
    }

    fun playMovie(item: CatalogItem, fromStart: Boolean = false) {
        val p = profile ?: return
        val resume = store.data(p.id).history[item.key]?.takeIf { !fromStart && it.fraction < 0.95f }?.positionMs ?: 0L
        push(Screen.Player(PlayRequest(item.key, item.title, lib.year(item)?.toString(), ordered(item.variants), resume, showKey = item.key)))
    }

    fun playEpisode(series: CatalogItem, episodes: List<Episode>, index: Int, fromStart: Boolean = false) {
        val p = profile ?: return
        val ep = episodes.getOrNull(index) ?: return
        val h = store.data(p.id).history[series.key]
        val resume = if (!fromStart && h != null && h.episodeId == ep.id && h.fraction < 0.95f) h.positionMs else 0L
        push(
            Screen.Player(
                PlayRequest(
                    series.key, series.title, "S${ep.season} · E${ep.number}  ${ep.title}", ordered(ep.variants), resume,
                    showKey = series.key, episodes = episodes, episodeIndex = index,
                ),
            ),
        )
    }

    fun playLive(item: CatalogItem, zap: List<CatalogItem> = emptyList()) {
        push(
            Screen.Player(
                PlayRequest(item.key, item.title, null, ordered(item.variants), isLive = true, zapList = zap.map { it.key }),
            ),
        )
    }

    fun playCatchup(channel: CatalogItem, prog: Programme) {
        val src = store.state.value.source ?: return
        val streamId = channel.variants.firstNotNullOfOrNull { it.streamId }
        if (src.type != SourceType.XTREAM || streamId == null || channel.archiveDays <= 0) {
            say("This channel has no catch-up")
            return
        }
        val url = XtreamClient(src).catchupUrl(streamId, prog.start, ((prog.stop - prog.start) / 60_000).toInt())
        push(
            Screen.Player(
                PlayRequest(
                    channel.key, prog.title, channel.title,
                    listOf(StreamVariant(url, channel.bestQuality, prog.title)), isCatchup = true,
                ),
            ),
        )
    }

    fun playRecording(rec: Recording) {
        push(
            Screen.Player(
                PlayRequest(
                    "rec:${rec.id}", rec.title, "Recording",
                    listOf(StreamVariant(android.net.Uri.fromFile(File(rec.file)).toString(), app.reelbox.tv.data.Quality.UNKNOWN, rec.title)),
                ),
            ),
        )
    }

    // ======================= Phone remote (see data/PhoneRemoteServer.kt) =======================

    /** Opens a title picked on the phone remote: details for movies/series, plays live channels. Any thread. */
    fun openFromRemote(key: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            val item = Graph.library.catalog.byKey[key] ?: return@post
            val p = profile
            val cur = current
            if (p == null || cur is Screen.Setup || cur is Screen.Profiles) return@post say("Pick a profile on the TV first")
            if (!lib.allowed(item, p)) return@post
            // Leave the player first, so Back from the new screen doesn't restart the old stream.
            while (stack.size > 1 && (current is Screen.Player || current is Screen.MultiView)) stack.removeAt(stack.lastIndex)
            open(item)
        }
    }

    /** The phone remote's Home button: back to GoldTv's home screen. Any thread. */
    fun homeFromRemote() {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (profile == null || current is Screen.Setup || current is Screen.Profiles) return@post
            tab = Tab.HOME
            reset(Screen.Main)
        }
    }

    /** Download the TV guide again right now (after changing the guide link in Settings). */
    fun reloadGuide() {
        val src = store.state.value.source ?: return
        val live = Graph.catalog.catalog.value.live
        val url = src.epgUrl.ifBlank { if (src.type == SourceType.XTREAM) XtreamClient(src).xmltvUrl() else "" }
        if (url.isBlank()) { say("No guide link set for this playlist"); return }
        say("Loading TV guide…")
        viewModelScope.launch { Graph.epg.load(url, live, force = true) }
    }
}
