package app.reelbox.tv.player

import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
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
import androidx.media3.ui.PlayerView
import app.reelbox.tv.Graph
import app.reelbox.tv.MainActivity
import app.reelbox.tv.data.SkipMarks
import app.reelbox.tv.data.TrackPref
import app.reelbox.tv.data.WatchEntry
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.PlayRequest
import app.reelbox.tv.ui.components.Focusable
import app.reelbox.tv.ui.components.VSpace
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(vm: AppViewModel, initial: PlayRequest) {
    val ctx = LocalContext.current
    val activity = ctx as MainActivity
    val store = Graph.store
    val settings = store.state.value.settings
    val profileId = vm.profile?.id ?: "default"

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
    val playerViewRef = remember { arrayOfNulls<PlayerView>(1) }
    val panelFocus = remember { FocusRequester() }

    val player = remember { PlayerFactory.build(ctx, settings) }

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

    fun load(index: Int, startMs: Long) {
        val v = req.variants.getOrNull(index)
        if (v == null) { errorText = "No playable source for this title. Press Back."; return }
        variantIndex = index
        errorText = null
        val pref = req.showKey?.let { store.data(profileId).trackPrefs[it] }
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverrides()
            .setPreferredAudioLanguage(pref?.audioLang)
            .setPreferredTextLanguage(pref?.subtitleLang)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, pref?.subtitlesOff == true)
            .build()
        player.setMediaItem(PlayerFactory.mediaItem(v.url), startMs)
        player.prepare()
        player.playWhenReady = true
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
        val (now, _) = Graph.epg.nowAndNext(ch.key)
        showBanner("${ch.number?.let { "$it  " } ?: ""}${ch.title}" + (now?.let { "  ·  ${it.title}" } ?: ""))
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

    // ---- (re)load whenever the request changes: first open, next episode, channel zap ----
    LaunchedEffect(req) {
        rebuffers.clear()
        load(0, req.startMs)
        if (req.isLive) {
            val (now, next) = Graph.epg.nowAndNext(req.itemKey)
            if (banner == null) showBanner(req.title + (now?.let { "  ·  ${it.title}" } ?: "") + (next?.let { "   Next: ${it.title}" } ?: ""))
        }
    }

    // ---- player events ----
    DisposableEffect(player) {
        var wasReady = false
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (!nextSource("Stream failed")) {
                    errorText = "Can't play this stream (${error.errorCodeName}). Press Back."
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> wasReady = true
                    Player.STATE_BUFFERING -> if (wasReady) {
                        val now = System.currentTimeMillis()
                        rebuffers.addLast(now)
                        while (rebuffers.isNotEmpty() && now - rebuffers.first() > 60_000) rebuffers.removeFirst()
                        if (rebuffers.size >= 3) { rebuffers.clear(); wasReady = false; nextSource("Stream stuttering") }
                    }
                    Player.STATE_ENDED -> {
                        if (req.episodeIndex >= 0 && settings.autoNextEpisode && !nextCancelled) playNextEpisode()
                        else if (!req.isLive) { saveProgress(); vm.pop() }
                        else if (!nextSource("Stream ended")) load(variantIndex, 0L) // live: reconnect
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
        activity.keepScreenOn(true)
        onDispose {
            saveProgress()
            player.removeListener(listener)
            player.release()
            activity.keepScreenOn(false)
        }
    }

    // ---- clock: position, progress saving, skip intro, next-episode countdown, banner timeout ----
    LaunchedEffect(Unit) {
        var tick = 0
        while (true) {
            delay(500)
            position = player.currentPosition
            duration = player.duration.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0L
            if (++tick % 20 == 0) saveProgress()
            if (banner != null && System.currentTimeMillis() - bannerAt > 4_500) banner = null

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
            val pv = playerViewRef[0]
            val code = e.keyCode
            val down = e.action == KeyEvent.ACTION_DOWN
            if (panelOpen) {
                if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU) {
                    if (down) panelOpen = false
                    return@handler true
                }
                return@handler false
            }
            if (errorText != null && code == KeyEvent.KEYCODE_BACK) { if (down) vm.pop(); return@handler true }
            val ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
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
            when (code) {
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_SETTINGS -> {
                    if (down) { pv?.hideController(); panelOpen = true }
                    true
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
                    if (down) { if (controllerVisible) pv?.hideController() else vm.pop() }
                    true
                }
                else -> false
            }
        }
        onDispose { activity.keyInterceptor = null }
    }

    // While the options panel is open the PlayerView must not keep the focus.
    LaunchedEffect(panelOpen) {
        val pv = playerViewRef[0]
        if (panelOpen) {
            pv?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            pv?.isFocusable = false
            delay(50)
            runCatching { panelFocus.requestFocus() }
        } else {
            pv?.isFocusable = true
            pv?.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            pv?.requestFocus()
        }
    }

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
            Column(Modifier.align(Alignment.TopStart).padding(36.dp)) {
                Text(req.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                req.subtitle?.let { Text(it, color = Color.White.copy(alpha = 0.75f)) }
                val v = req.variants.getOrNull(variantIndex)
                Text(
                    listOfNotNull(v?.quality?.label?.takeIf { it.isNotEmpty() }, if (req.variants.size > 1) "source ${variantIndex + 1}/${req.variants.size}" else null, "☰ / ▲ options")
                        .joinToString("  ·  "),
                    color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp,
                )
            }
        }

        banner?.let {
            Text(
                it, Modifier.align(Alignment.TopCenter).padding(top = 32.dp).background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(10.dp)).padding(horizontal = 20.dp, vertical = 10.dp),
                fontWeight = FontWeight.SemiBold,
            )
        }

        if (!controllerVisible && nextCountdown == null && skipIntroWindow() && !settings.autoSkipIntro) {
            Pill("Skip intro  ·  press OK", Modifier.align(Alignment.BottomEnd).padding(48.dp))
        }

        nextCountdown?.let { n ->
            val ep = req.episodes.getOrNull(req.episodeIndex + 1)
            Column(
                Modifier.align(Alignment.BottomEnd).padding(48.dp).width(380.dp)
                    .background(Color.Black.copy(alpha = 0.85f), RoundedCornerShape(14.dp)).padding(18.dp),
            ) {
                Text("Next episode in $n", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                ep?.let { Text("S${it.season} · E${it.number}  ${it.title}", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                VSpace(6.dp)
                Text("OK = play now   ·   Back = keep watching", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
            }
        }

        errorText?.let {
            Text(it, Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(12.dp)).padding(24.dp), color = Color(0xFFFF8A80))
        }

        if (panelOpen) {
            OptionsPanel(
                vm = vm, req = req, player = player, variantIndex = variantIndex, position = position, duration = duration,
                tracksVersion = tracksVersion, focus = panelFocus,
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
            )
        }
    }
}

@Composable
private fun Pill(text: String, modifier: Modifier) {
    Text(
        text, modifier.background(Color.White, RoundedCornerShape(50)).padding(horizontal = 22.dp, vertical = 12.dp),
        color = Color.Black, fontWeight = FontWeight.Bold,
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
    onClose: () -> Unit,
    onSource: (Int) -> Unit,
    onMark: (String) -> Unit,
    onTrackPref: (TrackPref) -> Unit,
) {
    @Suppress("UNUSED_VARIABLE") val v = tracksVersion // recompose when tracks change
    val tracks = player.currentTracks
    val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    val text = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
    var first = true
    fun firstMod(): Modifier = if (first) { first = false; Modifier.focusRequester(focus) } else Modifier

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))) {
        Column(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(440.dp)
                .background(Color(0xF015151B)).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(req.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (duration > 0) Text("${fmt(position)} / ${fmt(duration)}", color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)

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
                Text("Mark them once; every episode of this show will use them.", color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp)
                Option("Intro starts here (${fmt(position)})", false, Modifier) { onMark("introStart") }
                Option("Intro ends here (${fmt(position)})", false, Modifier) { onMark("introEnd") }
                Option("Credits start here (${fmt(position)})", false, Modifier) { onMark("credits") }
                Option("Clear saved marks", false, Modifier) { onMark("clear") }
            }

            VSpace(8.dp)
            Option("Close", false, Modifier) { onClose() }
        }
    }
}

private fun currentPref(vm: AppViewModel, req: PlayRequest): TrackPref {
    val pid = vm.profile?.id ?: "default"
    return req.showKey?.let { Graph.store.data(pid).trackPrefs[it] } ?: TrackPref()
}

@Composable
private fun Header(text: String) {
    Text(text, Modifier.padding(top = 14.dp, bottom = 2.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
}

@Composable
private fun Option(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Focusable(onClick, modifier.fillMaxWidth(), focusScale = 1.02f, shape = RoundedCornerShape(8.dp)) { f ->
        Row(
            Modifier.fillMaxWidth().background(if (f) Color.White else if (selected) Color.White.copy(alpha = 0.12f) else Color.Transparent).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (selected) "✓  " else "    ", color = if (f) Color.Black else MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Text(label, color = if (f) Color.Black else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
