package app.reelbox.tv.player

import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import app.reelbox.tv.Graph
import app.reelbox.tv.MainActivity
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.Catchup
import app.reelbox.tv.data.Recents
import app.reelbox.tv.data.SkipMarks
import app.reelbox.tv.data.TrackPref
import app.reelbox.tv.data.WatchEntry
import app.reelbox.tv.net.NetworkMonitor
import app.reelbox.tv.net.VpnGate
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.GoldTokens
import app.reelbox.tv.ui.PlayRequest
import app.reelbox.tv.ui.Screen
import app.reelbox.tv.ui.Tab
import app.reelbox.tv.ui.TabularNumbers
import app.reelbox.tv.ui.components.Focusable
import app.reelbox.tv.ui.components.ReminderHost
import app.reelbox.tv.ui.components.VSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Errors where retrying the same URL can't help: go straight to another source. */
private val FATAL_ERRORS = setOf(
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
    PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
)

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(vm: AppViewModel, initial: PlayRequest) {
    val ctx = LocalContext.current
    val activity = ctx as MainActivity
    val store = Graph.store
    val settings = store.state.value.settings
    val profileId = vm.profile?.id ?: "default"
    val live = initial.isLive
    val preset = settings.bufferPreset

    var req by remember { mutableStateOf(initial) }
    var variantIndex by remember { mutableIntStateOf(0) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var controllerVisible by remember { mutableStateOf(false) }
    var panelOpen by remember { mutableStateOf(false) }
    var banner by remember { mutableStateOf<String?>(null) }
    var bannerAt by remember { mutableLongStateOf(0L) }
    var nextCountdown by remember { mutableStateOf<Int?>(null) }
    var nextCancelled by remember { mutableStateOf(false) }
    var autoSkipped by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var tracksVersion by remember { mutableIntStateOf(0) }
    val rebuffers = remember { ArrayDeque<Long>() }
    val wasReady = remember { booleanArrayOf(false) }
    val playerViewRef = remember { arrayOfNulls<PlayerView>(1) }
    val panelFocus = remember { FocusRequester() }
    // ---- catch-up quick menu (Rewind / hold Left on a live channel with an archive) ----
    var catchupOpen by remember { mutableStateOf(false) }
    val catchupFocus = remember { FocusRequester() }
    /** Left held: [0] = long press already fired for this hold. */
    val leftHeld = remember { booleanArrayOf(false) }
    // ---- dead-channel detection: [0] = success recorded, [1] = failure recorded (once per opening) ----
    val healthFlags = remember { booleanArrayOf(false, false) }
    val healthPlayedMs = remember { longArrayOf(0L) }
    /** HTTP status of the last playback error (0 = none / not HTTP). */
    val lastHttpCode = remember { intArrayOf(0) }
    // ---- Back to Live TV without a reconnect (see LiveHandoff): [0] = the player now belongs to the hand-off ----
    val handedOff = remember { booleanArrayOf(false) }
    val listenerRef = remember { arrayOfNulls<Player.Listener>(1) }
    // ---- live TV extras (TiviMate-style): channel list on OK, info banner, number jump, last channel ----
    var channelListOpen by remember { mutableStateOf(false) }
    val channelListFocus = remember { FocusRequester() }
    /** When the channel info banner was asked for (0 = hidden). */
    var infoAt by remember { mutableLongStateOf(0L) }
    /** OK opened the channel list on key-down: its key-up must not press the row that just got the focus. */
    val okSwallow = remember { booleanArrayOf(false) }
    /** Channel number being typed on the remote's digits. */
    var typedNumber by remember { mutableStateOf("") }
    /** [0] = live channel on screen, [1] = the one before it (last-channel button). */
    val liveHistory = remember { arrayOfNulls<String>(2) }
    // ---- sleep timer (see SleepTimer.kt): playback stopped, OK starts it again ----
    var sleeping by remember { mutableStateOf(false) }
    val sleepWarned = remember { booleanArrayOf(false) }
    /** Picture shape: "fit" | "stretch" | "zoom" (Settings → kept for next time). */
    var resizeMode by remember { mutableStateOf(settings.videoResize) }

    // ---- smooth playback / self-heal state ----
    var reconnects by remember { mutableIntStateOf(0) }
    var healing by remember { mutableStateOf(false) }
    var waitingForNet by remember { mutableStateOf(false) }
    /** "Only play when VPN is on" and the VPN is down: playback stopped until it's back. */
    var vpnBlocked by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(settings.showStreamStats) }
    var loadedUrl by remember { mutableStateOf("") }
    var altFormatTried by remember { mutableStateOf(false) }
    var wrappedSources by remember { mutableStateOf(false) }
    var lastResumeAt by remember { mutableLongStateOf(0L) }
    val healJob = remember { arrayOfNulls<Job>(1) }
    val scope = rememberCoroutineScope()
    val online by NetworkMonitor.online.collectAsState()

    val stats = remember { StreamStats() }
    val player = remember {
        PlayerFactory.build(ctx, settings, if (live) PlayerFactory.Mode.LIVE else PlayerFactory.Mode.VOD, stats)
    }
    val watchdog = remember { StallWatchdog(live, preset) }

    fun now(): Long = SystemClock.elapsedRealtime()

    // NetworkMonitor can't see the network on API 22 (Fire OS 5): never hold playback back on it there.
    fun offlineNow(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !NetworkMonitor.online.value

    fun showBanner(text: String) { banner = text; bannerAt = System.currentTimeMillis() }

    fun marks(): SkipMarks? = req.showKey?.let { store.state.value.skipMarks[it] }
    fun setMarks(f: (SkipMarks) -> SkipMarks) {
        val k = req.showKey ?: return
        store.update { s -> s.copy(skipMarks = s.skipMarks + (k to f(s.skipMarks[k] ?: SkipMarks()))) }
    }

    fun saveProgress() {
        if (req.isLive || req.isCatchup || req.itemKey.startsWith("rec:")) return
        val dur = player.duration.takeIf { it > 0 && it != C.TIME_UNSET } ?: return
        val pos = player.currentPosition
        val ep = req.episodes.getOrNull(req.episodeIndex)
        store.updateProfile(profileId) { d ->
            d.copy(
                history = d.history + (req.itemKey to WatchEntry(req.itemKey, pos, dur, System.currentTimeMillis(), ep?.id, ep?.season, ep?.number)),
                episodeProgress = if (ep != null) d.episodeProgress + (ep.id to (pos.toFloat() / dur)) else d.episodeProgress,
            )
        }
    }

    fun load(index: Int, startMs: Long, urlOverride: String? = null) {
        val v = req.variants.getOrNull(index)
        if (v == null) { errorText = "No playable source for this title. Press Back."; return }
        healJob[0]?.cancel()
        // Xtream live: use the format chosen in Settings even if the playlist wasn't reloaded.
        val url = urlOverride ?: if (req.isLive) PlayerFactory.liveUrlFor(v.url, settings.liveFormat) else v.url
        variantIndex = index
        loadedUrl = url
        errorText = null
        wasReady[0] = false
        val pref = req.showKey?.let { store.data(profileId).trackPrefs[it] }
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverrides()
            .setPreferredAudioLanguage(pref?.audioLang)
            .setPreferredTextLanguage(pref?.subtitleLang)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, pref?.subtitlesOff == true)
            .build()
        val item = PlayerFactory.mediaItem(url, req.isLive, preset)
        // Live starts at its default position (a safe distance behind the live edge), never at 0.
        if (req.isLive) player.setMediaItem(item) else player.setMediaItem(item, startMs)
        if (vpnBlocked) return // starts when the VPN is back
        player.prepare()
        player.playWhenReady = true
        watchdog.onLoad(now())
    }

    /** Fresh connection to the same source: live jumps back to the live edge, VOD keeps its position. */
    fun reconnect() {
        if (vpnBlocked || sleeping) return
        if (loadedUrl.isEmpty()) { load(variantIndex, req.startMs); return }
        healJob[0]?.cancel()
        errorText = null
        healing = true
        wasReady[0] = false
        val item = PlayerFactory.mediaItem(loadedUrl, req.isLive, preset)
        if (req.isLive) player.setMediaItem(item) else player.setMediaItem(item, player.currentPosition.coerceAtLeast(0L))
        player.prepare()
        player.playWhenReady = true
        watchdog.onLoad(now())
    }

    /** Broken or stuttering source → try the next copy of the same title, keeping the position. */
    fun nextSource(reason: String): Boolean {
        val next = variantIndex + 1
        if (next >= req.variants.size) return false
        val pos = if (req.isLive) 0L else player.currentPosition
        load(next, pos)
        val q = req.variants[next].quality.label.ifEmpty { "another" }
        showBanner("$reason – switched to $q source")
        return true
    }

    /** Next source, then the same channel in the other format (ts ↔ m3u8), then the first source once more. */
    fun switchSource(reason: String): Boolean {
        if (nextSource(reason)) return true
        if (req.isLive && !altFormatTried) {
            val alt = PlayerFactory.alternateLiveUrl(loadedUrl)
            if (alt != null) {
                altFormatTried = true
                load(variantIndex, 0L, alt)
                showBanner("$reason – trying ${if (PlayerFactory.isHls(alt)) "HLS" else "MPEG-TS"} instead")
                return true
            }
        }
        if (req.variants.size > 1 && !wrappedSources) {
            wrappedSources = true
            load(0, if (req.isLive) 0L else player.currentPosition)
            showBanner("$reason – retrying the first source")
            return true
        }
        return false
    }

    fun giveUp(detail: String?) {
        healJob[0]?.cancel()
        healing = false
        player.stop()
        // Every retry and source failed before the channel ever played properly: remember it (Live TV dims/hides
        // channels that keep failing). Once per opening, so pressing OK to retry doesn't count twice.
        if (req.isLive && !healthFlags[0] && !healthFlags[1]) {
            healthFlags[1] = true
            Graph.health.recordFailure(req.itemKey, lastHttpCode[0])
        }
        errorText = (if (req.isLive) "This channel isn't responding right now." else "Can't play this right now.") +
            (detail?.let { " ($it)" } ?: "") + "\nOK = try again   ·   Back = leave"
    }

    /** One step up the recovery ladder: reconnect → other source → give up (bounded by StallWatchdog). */
    fun heal(reason: String, fatal: Boolean = false, detail: String? = null) {
        if (errorText != null || vpnBlocked || handedOff[0]) return
        if (offlineNow()) { waitingForNet = true; return }
        when (watchdog.nextStep(fatal)) {
            StallWatchdog.Action.RECONNECT -> reconnect()
            StallWatchdog.Action.SWITCH_SOURCE -> if (!switchSource(reason)) {
                if (fatal) giveUp(detail ?: reason) else reconnect()
            }
            StallWatchdog.Action.GIVE_UP -> giveUp(detail ?: reason)
        }
        reconnects = watchdog.totalReconnects
    }

    fun scheduleHeal(reason: String, fatal: Boolean, detail: String?, delayMs: Long) {
        healJob[0]?.cancel()
        healJob[0] = scope.launch {
            delay(delayMs)
            heal(reason, fatal, detail)
        }
    }

    /** OK on the error message: start over with a clean slate. */
    fun retryNow() {
        watchdog.forgive(now())
        altFormatTried = false
        wrappedSources = false
        load(0, if (req.isLive) 0L else player.currentPosition.coerceAtLeast(0L))
    }

    /** Wi-Fi / VPN came back or switched: reconnect right away instead of waiting for timeouts. */
    fun resumeAfterNetwork() {
        val t = now()
        if (t - lastResumeAt < 3_000) return
        lastResumeAt = t
        waitingForNet = false
        if (errorText != null || vpnBlocked) return
        watchdog.forgive(t) // the outage wasn't the stream's fault
        // Live: the old socket is dead, jump back in at the live edge. VOD: only if it actually stopped
        // (failed while offline → IDLE, or stuck buffering); otherwise it keeps playing from its buffer.
        val state = player.playbackState
        if (req.isLive || state == Player.STATE_IDLE || state == Player.STATE_BUFFERING) reconnect()
    }

    fun playNextEpisode() {
        val ni = req.episodeIndex + 1
        val ep = req.episodes.getOrNull(ni)
        saveProgress()
        if (ep == null) { vm.pop(); return }
        nextCountdown = null
        nextCancelled = false
        autoSkipped = false
        req = req.copy(subtitle = "S${ep.season} · E${ep.number}  ${ep.title}", variants = vm.ordered(ep.variants), startMs = 0, episodeIndex = ni)
    }

    fun zap(dir: Int) {
        val list = req.zapList
        if (list.isEmpty()) return
        val i = list.indexOf(req.itemKey)
        val nk = list[((if (i < 0) 0 else i + dir) + list.size) % list.size]
        val ch = Graph.catalog.catalog.value.byKey[nk] ?: return
        req = PlayRequest(ch.key, ch.title, null, vm.ordered(ch.variants), isLive = true, zapList = list)
        banner = null
        infoAt = System.currentTimeMillis()
    }

    /** Live: switch to [ch] without leaving the player; [zapKeys] becomes the Up/Down list (empty = keep it). */
    fun switchTo(ch: CatalogItem, zapKeys: List<String>) {
        if (!live || !req.isLive) { vm.openFromRemote(ch.key); return }
        if (ch.key == req.itemKey) { infoAt = System.currentTimeMillis(); return }
        req = PlayRequest(ch.key, ch.title, null, vm.ordered(ch.variants), isLive = true, zapList = zapKeys.ifEmpty { req.zapList })
        banner = null
        infoAt = System.currentTimeMillis()
    }

    /** Last-channel button (⏩, LAST_CHANNEL, or 0 on its own): back to the channel watched before this one. */
    fun lastChannel() {
        val k = liveHistory[1]?.takeIf { it != req.itemKey } ?: Recents.previous(req.itemKey)
        val ch = k?.let { Graph.catalog.catalog.value.byKey[it] }?.takeIf { Graph.library.allowed(it, vm.profile) }
        if (ch == null) showBanner("No previous channel yet") else switchTo(ch, emptyList())
    }

    /** Channel [n] as numbered in the list being zapped (the provider's numbers when it has them). */
    fun channelByNumber(n: Int): CatalogItem? {
        val byKey = Graph.catalog.catalog.value.byKey
        val zapItems = req.zapList.mapNotNull { byKey[it] }
        val numbered = zapItems.any { it.number != null }
        val inZap = if (numbered) zapItems.firstOrNull { it.number == n } else zapItems.getOrNull(n - 1)
        return inZap ?: Graph.library.live(vm.profile).firstOrNull { it.number == n }
    }

    fun commitNumber() {
        val n = typedNumber.toIntOrNull()
        typedNumber = ""
        if (n == null) return
        val ch = channelByNumber(n)
        if (ch == null) showBanner("No channel $n") else switchTo(ch, emptyList())
    }

    /** Lists for the channel panel: the list being zapped (or all channels), Favorites, Recent. */
    fun channelTabs(): List<ChannelTab> {
        val lib = Graph.library
        val p = vm.profile
        val byKey = Graph.catalog.catalog.value.byKey
        fun items(keys: Collection<String>) = keys.mapNotNull { k -> byKey[k]?.takeIf { it.kind == app.reelbox.tv.data.Kind.LIVE && lib.allowed(it, p) } }
        val zapItems = items(req.zapList)
        val favKeys = p?.let { store.data(it.id).favorites }.orEmpty()
        return listOfNotNull(
            if (zapItems.isNotEmpty()) ChannelTab("Channels", zapItems) else ChannelTab("All channels", lib.live(p)),
            ChannelTab("♥ Favorites", items(favKeys)),
            ChannelTab("↺ Recent", items(Recents.list())),
        )
    }

    /** Sleep timer ran out: stop, let the TV sleep. OK wakes it up again. */
    fun fallAsleep() {
        sleeping = true
        sleepWarned[0] = false
        SleepTimer.set(0)
        saveProgress()
        healJob[0]?.cancel()
        healing = false
        player.playWhenReady = false
        if (req.isLive) player.stop()
        channelListOpen = false
        panelOpen = false
        activity.keepScreenOn(false)
    }

    fun wakeUp() {
        sleeping = false
        activity.keepScreenOn(true)
        watchdog.forgive(now())
        if (req.isLive) reconnect() else player.play()
    }

    /** The live channel on screen, if its provider keeps an archive we can play from. */
    fun catchupChannel(): CatalogItem? =
        if (req.isLive) Graph.catalog.catalog.value.byKey[req.itemKey]?.takeIf { Catchup.supported(it) } else null

    fun openCatchup() {
        playerViewRef[0]?.hideController()
        panelOpen = false
        catchupOpen = true
    }

    fun skipIntroWindow(): Boolean {
        val m = marks() ?: return false
        val end = m.introEndMs ?: return false
        val start = (m.introStartMs ?: 0L) - 5_000
        return position in start until (end - 2_000)
    }

    fun creditsStart(): Long? {
        if (req.episodeIndex < 0 || req.episodeIndex + 1 >= req.episodes.size || duration <= 0) return null
        val len = marks()?.creditsLengthMs ?: 15_000L
        return duration - len
    }

    /**
     * Back on a live channel opened from Live TV: the stream keeps playing and shrinks into the preview
     * window instead of being torn down and reconnected there. Anything unusual (error, VPN gate, not
     * playing, opened from elsewhere) falls back to a plain pop.
     */
    fun canRetract(): Boolean {
        if (!req.isLive || req.isCatchup || errorText != null || vpnBlocked || waitingForNet) return false
        if (loadedUrl.isEmpty() || player.playerError != null) return false
        val st = player.playbackState
        if (st != Player.STATE_READY && st != Player.STATE_BUFFERING) return false
        if (VpnGate.isNetworkUrl(loadedUrl) && !VpnGate.canPlay()) return false
        val s = vm.stack
        return s.size >= 2 && s[s.size - 2] == Screen.Main && vm.tab == Tab.LIVE && s.last() is Screen.Player
    }

    fun retractToLive(): Boolean {
        if (handedOff[0] || !canRetract()) return false
        handedOff[0] = true
        // From here this screen must not touch the player: no healing, reconnects or stats.
        healJob[0]?.cancel()
        healing = false
        listenerRef[0]?.let { player.removeListener(it) }
        player.removeAnalyticsListener(stats)
        LiveHandoff.begin(player, req.itemKey, loadedUrl, vm.current)
        return true
    }

    // ---- (re)load whenever the request changes: first open, next episode, channel zap ----
    LaunchedEffect(req) {
        rebuffers.clear()
        healthFlags[0] = false
        healthFlags[1] = false
        healthPlayedMs[0] = 0L
        lastHttpCode[0] = 0
        altFormatTried = false
        wrappedSources = false
        healing = false
        watchdog.forgive(now())
        load(0, req.startMs)
        if (req.isLive) {
            // Channel banner (number, now / next, progress) for a few seconds after every change.
            infoAt = System.currentTimeMillis()
            if (liveHistory[0] != req.itemKey) {
                liveHistory[1] = liveHistory[0]
                liveHistory[0] = req.itemKey
            }
        }
    }

    // ---- player events ----
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                lastHttpCode[0] = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: 0
                if (vpnBlocked) return
                // HLS fell behind the live window: jump back to the live edge, no fuss.
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && watchdog.noteBehindLiveWindow(now())) {
                    reconnects = watchdog.totalReconnects
                    healing = true
                    player.seekToDefaultPosition()
                    player.prepare()
                    player.playWhenReady = true
                    watchdog.onLoad(now())
                    return
                }
                // No network: wait for it to come back (NetworkMonitor), don't burn through sources.
                if (offlineNow()) { waitingForNet = true; return }
                val fatal = error.errorCode in FATAL_ERRORS
                scheduleHeal("Stream failed", fatal, error.errorCodeName, if (fatal) 0L else 750L)
            }

            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> { wasReady[0] = true; healing = false }
                    Player.STATE_BUFFERING -> if (wasReady[0]) {
                        val now = System.currentTimeMillis()
                        rebuffers.addLast(now)
                        while (rebuffers.isNotEmpty() && now - rebuffers.first() > 60_000) rebuffers.removeFirst()
                        if (rebuffers.size >= 3) { rebuffers.clear(); wasReady[0] = false; nextSource("Stream stuttering") }
                    }
                    Player.STATE_ENDED -> {
                        if (req.episodeIndex >= 0 && settings.autoNextEpisode && !nextCancelled) playNextEpisode()
                        else if (!req.isLive) { saveProgress(); vm.pop() }
                        else heal("Stream ended") // live: the server closed the stream → reconnect (bounded)
                    }
                    else -> Unit
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                tracksVersion++
                val key = req.showKey ?: return
                val pref = store.data(profileId).trackPrefs[key] ?: TrackPref()
                fun langs(type: Int) = tracks.groups.filter { it.type == type }.flatMap { g -> (0 until g.length).mapNotNull { g.getTrackFormat(it).language } }
                fun selected(type: Int) = tracks.groups.filter { it.type == type && it.isSelected }
                    .firstNotNullOfOrNull { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it).language } }
                val audio = selected(C.TRACK_TYPE_AUDIO)
                val text = selected(C.TRACK_TYPE_TEXT)
                val hasText = langs(C.TRACK_TYPE_TEXT).isNotEmpty()
                // Only remember a change when the saved choice was available and the user picked something else.
                var p = pref
                if (audio != null && audio != pref.audioLang && (pref.audioLang == null || pref.audioLang in langs(C.TRACK_TYPE_AUDIO))) p = p.copy(audioLang = audio)
                if (hasText && text != null && text != pref.subtitleLang) p = p.copy(subtitleLang = text, subtitlesOff = false)
                if (p != pref) store.updateProfile(profileId) { d -> d.copy(trackPrefs = d.trackPrefs + (key to p)) }
            }
        }
        player.addListener(listener)
        listenerRef[0] = listener
        activity.keepScreenOn(true)
        // A manual "Check this group" must never compete with real playback for the provider's connections.
        Graph.health.stopCheck("Stopped: playback started.")
        onDispose {
            healJob[0]?.cancel()
            saveProgress()
            player.removeListener(listener)
            if (handedOff[0]) {
                // The Live TV preview owns it now. Only unhook our view (it won't clear the surface the
                // overlay/preview has already taken over).
                runCatching { playerViewRef[0]?.player = null }
            } else {
                player.release()
            }
            DisplayModeMatcher.restore(activity)
            activity.keepScreenOn(false)
        }
    }

    // ---- stall watchdog: reconnect silently, then fall over to another source, never sit on a frozen frame ----
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            if (errorText != null || vpnBlocked || handedOff[0]) continue
            if (waitingForNet) {
                if (!offlineNow()) resumeAfterNetwork()
                continue
            }
            val reason = watchdog.check(player, now()) ?: continue
            if (offlineNow()) { waitingForNet = true; continue }
            heal(reason)
        }
    }

    // ---- network / VPN changes: drop dead sockets and reconnect at once ----
    LaunchedEffect(Unit) {
        NetworkMonitor.changes.collectLatest {
            withContext(Dispatchers.IO) { PlayerFactory.onNetworkChanged() }
            delay(1_200) // VPNs often flap for a moment while (re)connecting or switching server
            if (handedOff[0]) return@collectLatest
            if (offlineNow()) waitingForNet = true else resumeAfterNetwork()
        }
    }
    // ---- "Only play when VPN is on": stop the moment the VPN drops, carry on when it's back ----
    LaunchedEffect(Unit) {
        VpnGate.blocked.collect { blocked ->
            if (handedOff[0]) return@collect
            if (blocked && req.variants.any { VpnGate.isNetworkUrl(it.url) }) {
                if (!vpnBlocked) {
                    healJob[0]?.cancel()
                    healing = false
                    vpnBlocked = true
                    saveProgress()
                    player.stop() // keeps the item and position for the resume
                }
            } else if (vpnBlocked) {
                vpnBlocked = false
                lastResumeAt = now() // the network-change handler doesn't need to reconnect again
                watchdog.forgive(now())
                if (errorText == null) reconnect()
            }
        }
    }
    LaunchedEffect(online) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || handedOff[0]) return@LaunchedEffect
        if (!online) waitingForNet = true
        else if (waitingForNet) resumeAfterNetwork()
    }

    // ---- clock: position, progress saving, skip intro, next-episode countdown, banner timeout ----
    LaunchedEffect(Unit) {
        var tick = 0
        var matchedFps = 0f
        while (true) {
            delay(500)
            if (handedOff[0]) continue
            position = player.currentPosition
            duration = player.duration.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0L
            if (++tick % 20 == 0) saveProgress()
            // Played for 10 s: the channel works, clear any offline mark.
            if (req.isLive && !healthFlags[0] && player.isPlaying) {
                healthPlayedMs[0] += 500
                if (healthPlayedMs[0] >= 10_000) {
                    healthFlags[0] = true
                    Graph.health.recordSuccess(req.itemKey)
                    // Really watched (not just zapped past): the "Recent" list and the last-channel button.
                    if (!req.isCatchup) Recents.add(req.itemKey)
                }
            }
            if (banner != null && System.currentTimeMillis() - bannerAt > 4_500) banner = null
            if (infoAt != 0L && System.currentTimeMillis() - infoAt > 5_000) infoAt = 0L
            // Sleep timer: a warning a minute before, then stop.
            if (SleepTimer.deadline != 0L && !sleeping) {
                val left = SleepTimer.remainingMs()
                if (left <= 0L) fallAsleep()
                else if (left <= 60_000L && !sleepWarned[0]) {
                    sleepWarned[0] = true
                    showBanner("Sleep timer: playback stops in 1 minute (☰ to change)")
                }
            }

            if (settings.frameRateMatching) {
                val fps = player.videoFormat?.frameRate ?: 0f
                if (fps > 1f && abs(fps - matchedFps) > 0.01f) {
                    matchedFps = fps
                    DisplayModeMatcher.match(activity, fps)
                }
            }

            if (settings.autoSkipIntro && !autoSkipped && skipIntroWindow()) {
                marks()?.introEndMs?.let { player.seekTo(it) }
                autoSkipped = true
                showBanner("Intro skipped")
            }
            val cs = creditsStart()
            if (cs != null && settings.autoNextEpisode && !nextCancelled && position >= cs && player.isPlaying) {
                val left = ((duration - position) / 1000).toInt()
                val sinceCredits = ((position - cs) / 1000).toInt()
                nextCountdown = (10 - sinceCredits).coerceAtMost(left).coerceAtLeast(0)
                if (nextCountdown == 0 || position >= cs + 10_000) playNextEpisode()
            } else if (nextCountdown != null && (cs == null || position < cs)) {
                nextCountdown = null
            }
        }
    }

    // ---- remote keys ----
    DisposableEffect(Unit) {
        activity.keyInterceptor = handler@{ e ->
            // Retracting into Live TV: this screen is on its way out, swallow everything until it's gone.
            if (handedOff[0]) return@handler true
            val pv = playerViewRef[0]
            val code = e.keyCode
            val down = e.action == KeyEvent.ACTION_DOWN
            val isOk = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
            // Rest of the OK press that opened the channel list.
            if (okSwallow[0] && isOk) {
                if (!down) okSwallow[0] = false
                return@handler true
            }
            if (sleeping) {
                // Asleep: OK wakes it up, Back leaves as usual; nothing else does anything.
                if (isOk) { if (down && e.repeatCount == 0) wakeUp(); return@handler true }
                if (code != KeyEvent.KEYCODE_BACK) return@handler true
            }
            if (channelListOpen) {
                if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU) {
                    if (down) channelListOpen = false
                    return@handler true
                }
                return@handler false
            }
            if (panelOpen) {
                if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU) {
                    if (down) panelOpen = false
                    return@handler true
                }
                return@handler false
            }
            if (catchupOpen) {
                if (code == KeyEvent.KEYCODE_DPAD_LEFT && leftHeld[0]) {
                    // Rest of the hold that opened the menu.
                    if (!down) leftHeld[0] = false
                    return@handler true
                }
                if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                    if (down) catchupOpen = false
                    return@handler true
                }
                return@handler false
            }
            val ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
            if (errorText != null && code == KeyEvent.KEYCODE_BACK) { if (down) vm.pop(); return@handler true }
            if (errorText != null && ok && !vpnBlocked) { if (down) retryNow(); return@handler true }
            // Next-episode overlay: OK = play now, Back = cancel
            if (nextCountdown != null) {
                if (ok) { if (down) playNextEpisode(); return@handler true }
                if (code == KeyEvent.KEYCODE_BACK) { if (down) { nextCancelled = true; nextCountdown = null }; return@handler true }
            }
            // Skip intro: OK while the hint is showing and the controls are hidden
            if (ok && !controllerVisible && skipIntroWindow()) {
                if (down) { marks()?.introEndMs?.let { player.seekTo(it) }; showBanner("Intro skipped") }
                return@handler true
            }
            if (live && req.isLive && errorText == null) {
                // Digits: type a channel number (it switches after a short pause, OK switches at once).
                val digit = when (code) {
                    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> code - KeyEvent.KEYCODE_0
                    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> code - KeyEvent.KEYCODE_NUMPAD_0
                    else -> -1
                }
                if (digit >= 0) {
                    if (down && e.repeatCount == 0) {
                        if (typedNumber.isEmpty() && digit == 0) lastChannel()
                        else if (typedNumber.length < 5) typedNumber += digit.toString()
                    }
                    return@handler true
                }
                if (typedNumber.isNotEmpty() && (ok || code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_DEL)) {
                    if (down) { if (ok) commitNumber() else typedNumber = typedNumber.dropLast(1) }
                    return@handler true
                }
                if (code == KeyEvent.KEYCODE_LAST_CHANNEL || code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                    if (down && e.repeatCount == 0) lastChannel()
                    return@handler true
                }
                // OK with the controls hidden: the channel list over the picture (TiviMate).
                if (ok && !controllerVisible && nextCountdown == null) {
                    if (down && e.repeatCount == 0) {
                        okSwallow[0] = true
                        infoAt = 0L
                        channelListOpen = true
                    }
                    return@handler true
                }
            }
            when (code) {
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_SETTINGS -> {
                    if (down) { pv?.hideController(); panelOpen = true }
                    true
                }
                // Catch-up channels: Rewind, or hold Left, opens "start from the beginning / earlier today".
                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    if (catchupChannel() != null) { if (down && e.repeatCount == 0) openCatchup(); true } else false
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (controllerVisible || catchupChannel() == null) false
                    else {
                        if (down) {
                            if (e.repeatCount == 0) leftHeld[0] = false
                            else if (!leftHeld[0]) { leftHeld[0] = true; openCatchup() }
                        } else if (!leftHeld[0]) {
                            pv?.showController() // short press: what Left did before (show the controls)
                        } else {
                            leftHeld[0] = false
                        }
                        true
                    }
                }
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    if (down && req.isLive) zap(if (code == KeyEvent.KEYCODE_CHANNEL_UP) -1 else 1)
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (controllerVisible) false
                    else if (req.isLive && req.zapList.isNotEmpty()) { if (down) zap(if (code == KeyEvent.KEYCODE_DPAD_UP) -1 else 1); true }
                    else if (code == KeyEvent.KEYCODE_DPAD_UP) { if (down) panelOpen = true; true }
                    else false
                }
                KeyEvent.KEYCODE_BACK -> {
                    if (down) { if (controllerVisible) pv?.hideController() else if (!retractToLive()) vm.pop() }
                    true
                }
                else -> false
            }
        }
        onDispose { activity.keyInterceptor = null }
    }

    // While the options panel (or the catch-up menu) is open the PlayerView must not keep the focus.
    LaunchedEffect(panelOpen, catchupOpen, channelListOpen) {
        val pv = playerViewRef[0]
        if (panelOpen || catchupOpen || channelListOpen) {
            pv?.hideController()
            pv?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            pv?.isFocusable = false
            delay(50)
            runCatching { (if (catchupOpen) catchupFocus else if (channelListOpen) channelListFocus else panelFocus).requestFocus() }
        } else {
            pv?.isFocusable = true
            pv?.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            pv?.requestFocus()
        }
    }

    // Typed channel number: switch after a short pause.
    LaunchedEffect(typedNumber) {
        if (typedNumber.isEmpty()) return@LaunchedEffect
        delay(1_800)
        commitNumber()
    }
    // Picture shape (Fit / Stretch / Zoom), from the options panel.
    LaunchedEffect(resizeMode) {
        playerViewRef[0]?.resizeMode = when (resizeMode) {
            "stretch" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            "zoom" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
    }
    // "Remind me" pop-ups set in the TV guide: Watch switches channel without leaving the player.
    ReminderHost(vm, onWatch = { ch -> switchTo(ch, emptyList()) })

    val accentArgb = MaterialTheme.colorScheme.primary.toArgb()
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    this.player = player
                    useController = true
                    controllerShowTimeoutMs = 4_000
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                    setShowSubtitleButton(true)
                    // Seek bar in the accent colour (styling only; the bar itself is Media3's own).
                    (findViewById<View>(androidx.media3.ui.R.id.exo_progress) as? DefaultTimeBar)?.apply {
                        setPlayedColor(accentArgb)
                        setScrubberColor(accentArgb)
                        setBufferedColor(0x66FFE9C2)
                        setUnplayedColor(0x33FFFFFF)
                    }
                    // Keep the last picture during a reconnect instead of flashing black, with a spinner on top.
                    setKeepContentOnPlayerReset(true)
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> controllerVisible = v == View.VISIBLE })
                    isFocusable = true
                    isFocusableInTouchMode = true
                    playerViewRef[0] = this
                    post { requestFocus() }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Title strip with the controls
        if (controllerVisible) {
            // Soft dark veil at the top so the title reads over any picture.
            Box(Modifier.align(Alignment.TopStart).fillMaxWidth().height(170.dp).background(TopVeil))
            Column(Modifier.align(Alignment.TopStart).padding(36.dp)) {
                Text(req.title, style = MaterialTheme.typography.headlineMedium, color = GoldTokens.TextHi)
                req.subtitle?.let { Text(it, color = GoldTokens.TextHi.copy(alpha = 0.78f)) }
                val v = req.variants.getOrNull(variantIndex)
                Text(
                    listOfNotNull(
                        v?.quality?.label?.takeIf { it.isNotEmpty() }, if (req.variants.size > 1) "source ${variantIndex + 1}/${req.variants.size}" else null,
                        "☰ / ▲ options", if (catchupChannel() != null) "⏪ / hold ◀ catch-up" else null,
                    )
                        .joinToString("  ·  "),
                    color = GoldTokens.TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        if (showStats) {
            StreamStatsOverlay(player, stats, reconnects, Modifier.align(Alignment.TopEnd).padding(24.dp))
        }

        banner?.let {
            Text(
                it, Modifier.align(Alignment.TopCenter).padding(top = 32.dp).osdCard(GoldTokens.ShapeM).padding(horizontal = 20.dp, vertical = 10.dp),
                fontWeight = FontWeight.SemiBold, color = GoldTokens.TextHi,
            )
        }

        if (vpnBlocked) {
            Text(
                VpnGate.BLOCKED_MESSAGE,
                Modifier.align(Alignment.Center).osdCard(GoldTokens.ShapeL).padding(24.dp),
                fontWeight = FontWeight.SemiBold, color = GoldTokens.TextHi,
            )
        } else if (waitingForNet && errorText == null) {
            Text(
                "Waiting for connection…  playback resumes by itself",
                Modifier.align(Alignment.BottomCenter).padding(bottom = 56.dp)
                    .osdCard(GoldTokens.ShapeM).padding(horizontal = 20.dp, vertical = 10.dp),
                fontWeight = FontWeight.SemiBold, color = GoldTokens.TextHi,
            )
        } else if (healing && errorText == null && !controllerVisible) {
            Text(
                "Reconnecting…",
                Modifier.align(Alignment.BottomStart).padding(36.dp)
                    .background(GoldTokens.GlassLight, GoldTokens.ShapeS).padding(horizontal = 12.dp, vertical = 6.dp),
                color = GoldTokens.TextDim, fontSize = 12.sp,
            )
        }

        if (!controllerVisible && nextCountdown == null && skipIntroWindow() && !settings.autoSkipIntro) {
            Pill("Skip intro  ·  press OK", Modifier.align(Alignment.BottomEnd).padding(48.dp))
        }

        nextCountdown?.let { n ->
            val ep = req.episodes.getOrNull(req.episodeIndex + 1)
            Column(
                Modifier.align(Alignment.BottomEnd).padding(48.dp).width(380.dp)
                    .osdCard(GoldTokens.ShapeL).padding(18.dp),
            ) {
                Text("Next episode in $n", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                ep?.let { Text("S${it.season} · E${it.number}  ${it.title}", color = GoldTokens.TextHi, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                VSpace(6.dp)
                Text("OK = play now   ·   Back = keep watching", color = GoldTokens.TextDim, fontSize = 12.sp)
            }
        }

        errorText?.takeIf { !vpnBlocked }?.let {
            Text(it, Modifier.align(Alignment.Center).osdCard(GoldTokens.ShapeL).padding(24.dp), color = Color(0xFFFF8A80))
        }

        if (panelOpen) {
            OptionsPanel(
                vm = vm, req = req, player = player, variantIndex = variantIndex, position = position, duration = duration,
                tracksVersion = tracksVersion, focus = panelFocus,
                statsOn = showStats,
                onClose = { panelOpen = false },
                onSource = { i -> load(i, if (req.isLive) 0L else player.currentPosition); panelOpen = false },
                onMark = { kind ->
                    val pos = player.currentPosition
                    when (kind) {
                        "introStart" -> setMarks { it.copy(introStartMs = pos) }
                        "introEnd" -> setMarks { it.copy(introEndMs = pos, introStartMs = it.introStartMs ?: 0L) }
                        "credits" -> if (duration > 0) setMarks { it.copy(creditsLengthMs = duration - pos) }
                        "clear" -> setMarks { SkipMarks() }
                    }
                    showBanner(
                        when (kind) {
                            "introStart" -> "Intro start saved for this show"
                            "introEnd" -> "Intro end saved – later episodes can skip it"
                            "credits" -> "Credits start saved – next episode will start here"
                            else -> "Skip marks cleared"
                        },
                    )
                    panelOpen = false
                },
                onTrackPref = { p ->
                    val k = req.showKey
                    if (k != null) store.updateProfile(profileId) { d -> d.copy(trackPrefs = d.trackPrefs + (k to p)) }
                },
                onToggleStats = {
                    val on = !showStats
                    showStats = on
                    store.updateSettings { it.copy(showStreamStats = on) }
                },
                onReconnect = {
                    panelOpen = false
                    watchdog.forgive(now())
                    reconnect()
                    showBanner("Reconnecting…")
                },
                onCatchupList = { openCatchup() },
                resizeMode = resizeMode,
                onResize = {
                    val next = when (resizeMode) { "fit" -> "stretch"; "stretch" -> "zoom"; else -> "fit" }
                    resizeMode = next
                    store.updateSettings { it.copy(videoResize = next) }
                },
                onChannelList = if (live && req.isLive) {
                    { panelOpen = false; channelListOpen = true }
                } else null,
            )
        }

        // Channel banner after every channel change (hidden while the controls or a panel are up).
        if (live && req.isLive && infoAt != 0L && !controllerVisible && !panelOpen && !channelListOpen && !catchupOpen && errorText == null) {
            LiveInfoBanner(
                Graph.catalog.catalog.value.byKey[req.itemKey], req.title,
                Modifier.align(Alignment.BottomCenter).padding(start = 48.dp, end = 48.dp, bottom = 36.dp).width(760.dp),
            )
        }

        if (typedNumber.isNotEmpty()) {
            Text(
                typedNumber, Modifier.align(Alignment.TopEnd).padding(36.dp).osdCard(GoldTokens.ShapeM).padding(horizontal = 22.dp, vertical = 10.dp),
                color = MaterialTheme.colorScheme.primary, fontSize = 34.sp, fontWeight = FontWeight.Bold, style = TabularNumbers,
            )
        }

        if (sleeping) {
            Box(Modifier.fillMaxSize().background(Color(0xCC000000))) {
                Text(
                    "Sleep timer ended – playback stopped.\nOK = keep watching   ·   Back = leave",
                    Modifier.align(Alignment.Center).osdCard(GoldTokens.ShapeL).padding(24.dp),
                    color = GoldTokens.TextHi, fontWeight = FontWeight.SemiBold,
                )
            }
        }

        if (channelListOpen) {
            val tabs = remember(req.itemKey) { channelTabs() }
            ChannelListPanel(
                tabs = tabs, currentKey = req.itemKey, focus = channelListFocus,
                onPick = { ch, list ->
                    channelListOpen = false
                    switchTo(ch, list.map { it.key })
                },
                onClose = { channelListOpen = false },
            )
        }

        if (catchupOpen) {
            val ch = catchupChannel()
            if (ch == null) {
                LaunchedEffect(Unit) { catchupOpen = false }
            } else {
                CatchupPanel(
                    ch = ch, focus = catchupFocus,
                    onPlay = { prog -> catchupOpen = false; vm.playCatchup(ch, prog) },
                    onClose = { catchupOpen = false },
                )
            }
        }
    }
}

/** Dark veil behind the title strip at the top of the picture. */
private val TopVeil = Brush.verticalGradient(listOf(Color(0xB3000000), Color(0x4D000000), Color.Transparent))

/** Translucent warm-black card used for every message drawn over the video. */
private fun Modifier.osdCard(shape: Shape): Modifier =
    background(GoldTokens.Glass, shape).border(1.dp, GoldTokens.Line, shape)

@Composable
private fun Pill(text: String, modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    Text(
        text, modifier.background(GoldTokens.accentBrush(accent), GoldTokens.Pill).padding(horizontal = 22.dp, vertical = 12.dp),
        color = GoldTokens.onAccent(accent), fontWeight = FontWeight.Bold,
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun OptionsPanel(
    vm: AppViewModel,
    req: PlayRequest,
    player: Player,
    variantIndex: Int,
    position: Long,
    duration: Long,
    tracksVersion: Int,
    focus: FocusRequester,
    statsOn: Boolean,
    onClose: () -> Unit,
    onSource: (Int) -> Unit,
    onMark: (String) -> Unit,
    onTrackPref: (TrackPref) -> Unit,
    onToggleStats: () -> Unit,
    onReconnect: () -> Unit,
    onCatchupList: () -> Unit,
    resizeMode: String = "fit",
    onResize: () -> Unit = {},
    onChannelList: (() -> Unit)? = null,
) {
    @Suppress("UNUSED_VARIABLE") val v = tracksVersion // recompose when tracks change
    val tracks = player.currentTracks
    val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    val text = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
    var first = true
    fun firstMod(): Modifier = if (first) { first = false; Modifier.focusRequester(focus) } else Modifier

    // The picture stays visible on the left; it darkens towards the panel on the right.
    Box(Modifier.fillMaxSize().background(PanelScrim)) {
        Column(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(440.dp)
                .background(GoldTokens.Glass)
                .drawBehind { drawRect(GoldTokens.LineStrong, size = Size(1.dp.toPx(), size.height)) }
                .verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                req.title, style = MaterialTheme.typography.titleLarge, color = GoldTokens.TextHi,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (duration > 0) {
                Text(
                    "${fmt(position)} / ${fmt(duration)}", color = MaterialTheme.colorScheme.primary,
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold, style = TabularNumbers,
                )
            }

            if (audio.isNotEmpty()) {
                Header("Audio")
                audio.forEach { g ->
                    for (i in 0 until g.length) {
                        if (!g.isTrackSupported(i)) continue
                        val f = g.getTrackFormat(i)
                        Option(PlayerFactory.describe(f), g.isTrackSelected(i), firstMod()) {
                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                            onTrackPref(currentPref(vm, req).copy(audioLang = f.language))
                        }
                    }
                }
            }

            Header("Subtitles")
            val textOff = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) || text.none { it.isSelected }
            Option("Off", textOff, firstMod()) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                onTrackPref(currentPref(vm, req).copy(subtitlesOff = true))
            }
            text.forEach { g ->
                for (i in 0 until g.length) {
                    if (!g.isTrackSupported(i)) continue
                    val f = g.getTrackFormat(i)
                    Option(PlayerFactory.describe(f), !textOff && g.isTrackSelected(i), Modifier) {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                        onTrackPref(currentPref(vm, req).copy(subtitleLang = f.language, subtitlesOff = false))
                    }
                }
            }

            if (req.variants.size > 1) {
                Header("Source")
                req.variants.forEachIndexed { i, s ->
                    Option("${s.quality.label.ifEmpty { "Source" }} · ${s.rawName}", i == variantIndex, Modifier) { onSource(i) }
                }
            }

            if (req.isLive) {
                val ch = Graph.catalog.catalog.value.byKey[req.itemKey]
                val (now, _) = Graph.epg.nowAndNext(req.itemKey)
                if (ch != null && now != null && ch.archiveDays > 0) {
                    Header("Catch-up")
                    Option("⟲  Start \"${now.title}\" over", false, Modifier) { onClose(); vm.playCatchup(ch, now) }
                }
                if (ch != null && Catchup.supported(ch)) {
                    if (now == null) Header("Catch-up")
                    Option("⏪  Earlier today…", false, Modifier) { onCatchupList() }
                }
                if (ch != null) {
                    Header("Multi-view")
                    val inMv = req.itemKey in Graph.store.state.value.multiView
                    Option(if (inMv) "Remove from multi-view" else "Add to multi-view", inMv, Modifier) {
                        Graph.store.update { s -> s.copy(multiView = if (inMv) s.multiView - req.itemKey else (s.multiView + req.itemKey).takeLast(4)) }
                        onClose()
                    }
                }
            } else if (req.showKey != null && req.episodeIndex >= 0) {
                Header("Skip intro & credits (saved for this show)")
                Text("Mark them once; every episode of this show will use them.", color = GoldTokens.TextDim, fontSize = 12.sp)
                Option("Intro starts here (${fmt(position)})", false, Modifier) { onMark("introStart") }
                Option("Intro ends here (${fmt(position)})", false, Modifier) { onMark("introEnd") }
                Option("Credits start here (${fmt(position)})", false, Modifier) { onMark("credits") }
                Option("Clear saved marks", false, Modifier) { onMark("clear") }
            }

            if (onChannelList != null) {
                Header("Channels")
                Option("☰  Channel list  (or OK while watching)", false, Modifier) { onChannelList() }
            }

            Header("Playback")
            // Each press moves on to the next choice; the panel stays open.
            Option(SleepTimer.label(), SleepTimer.minutes > 0, Modifier) { SleepTimer.cycle() }
            Option(
                "Picture: " + when (resizeMode) { "stretch" -> "Stretch (fill the screen)"; "zoom" -> "Zoom (crop the edges)"; else -> "Fit (whole picture)" },
                resizeMode != "fit", Modifier,
            ) { onResize() }
            Option("Stream stats overlay", statsOn, Modifier) { onToggleStats() }
            Option("Reconnect stream now", false, Modifier) { onReconnect() }

            VSpace(8.dp)
            Option("Close", false, Modifier) { onClose() }
        }
    }
}

private fun currentPref(vm: AppViewModel, req: PlayRequest): TrackPref {
    val pid = vm.profile?.id ?: "default"
    return req.showKey?.let { Graph.store.data(pid).trackPrefs[it] } ?: TrackPref()
}

/** Fades the video towards the options panel on the right. */
private val PanelScrim = Brush.horizontalGradient(listOf(Color(0x26000000), Color(0x8C000000)))

@Composable
private fun Header(text: String) {
    Text(
        text, Modifier.padding(top = 16.dp, bottom = 2.dp, start = 2.dp),
        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, letterSpacing = 0.3.sp,
    )
}

@Composable
private fun Option(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Focusable(onClick, modifier.fillMaxWidth(), focusScale = 1.02f, shape = GoldTokens.ShapeS) { f ->
        val accent = MaterialTheme.colorScheme.primary
        Row(
            Modifier.fillMaxWidth()
                .background(
                    when {
                        f -> GoldTokens.focusFill(accent)
                        selected -> Color.White.copy(alpha = 0.06f)
                        else -> Color.Transparent
                    },
                )
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (selected) "✓  " else "    ", color = accent, fontWeight = FontWeight.Bold)
            Text(
                label, color = if (f || selected) GoldTokens.TextHi else GoldTokens.TextDim,
                fontWeight = if (f) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
