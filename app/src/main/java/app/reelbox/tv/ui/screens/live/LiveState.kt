package app.reelbox.tv.ui.screens.live

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.nativeKeyEvent
import androidx.compose.ui.input.key.type
import androidx.media3.common.Player
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.GenreClassifier
import app.reelbox.tv.data.Programme
import app.reelbox.tv.ui.AppViewModel
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

// Tunables (kept small for a Fire TV Stick).
internal const val PREVIEW_DWELL_MS = 700L      // focus must rest this long before the preview starts a stream
internal const val UNMUTE_AFTER_MS = 600L       // preview starts muted, sound comes in once the picture is up
internal const val GROUP_DWELL_MS = 350L        // resting on a group shows its channels
internal const val NUMBER_TIMEOUT_MS = 1_500L   // typed channel number commits after this pause
internal const val LOGO_PX_W = 112              // decode logos at ~2x their on-screen size, never bigger
internal const val LOGO_PX_H = 64

internal const val GROUP_FAVORITES = "Favorites"
internal const val GROUP_ALL = "All"
private const val PROVIDER_PREFIX = "› "

/**
 * Live TV memory that must outlive the Live tab: the full-screen player replaces the whole main
 * screen, so anything kept in `remember` is gone when the user presses Back.
 */
internal object LiveMemory {
    var group: String = GROUP_ALL
    /** Channel the list focus was last on (focus anchor). */
    var focusKey: String? = null
    /** Set when we leave for full screen; the next Live tab composition puts focus back on [focusKey]. */
    var restoreFocus: Boolean = false
    /** Last two channels opened full screen, for "previous channel" recall. */
    var current: String? = null
    var previous: String? = null

    fun onPlay(key: String) {
        if (key != current) {
            previous = current
            current = key
        }
        focusKey = key
        restoreFocus = true
    }

    fun takeRestore(): String? = if (restoreFocus) {
        restoreFocus = false
        focusKey
    } else null
}

internal enum class Pane { NONE, GROUPS, CHANNELS }

/** Key → FocusRequester for rows that are currently composed. No recomposition when it changes. */
@Stable
internal class FocusRegistry {
    private val map = HashMap<String, FocusRequester>()
    fun register(key: String, r: FocusRequester) { map[key] = r }
    fun unregister(key: String, r: FocusRequester) { if (map[key] === r) map.remove(key) }
    operator fun get(key: String?): FocusRequester? = if (key == null) null else map[key]
}

@Composable
internal fun rememberRegisteredRequester(registry: FocusRegistry, key: String): FocusRequester {
    val r = remember { FocusRequester() }
    DisposableEffect(registry, key) {
        registry.register(key, r)
        onDispose { registry.unregister(key, r) }
    }
    return r
}

/** Wall clock that ticks once a minute, on the minute. Read it in draw/derived state, not in big lists. */
@Composable
internal fun rememberMinuteClock(): State<Long> = produceState(System.currentTimeMillis()) {
    while (true) {
        val now = System.currentTimeMillis()
        delay(60_000L - now % 60_000L + 50L)
        value = System.currentTimeMillis()
    }
}

private val timeFormat: DateFormat by lazy { DateFormat.getTimeInstance(DateFormat.SHORT) }
internal fun timeText(t: Long): String = timeFormat.format(Date(t))

private val NO_PROGRAMMES: Pair<Programme?, Programme?> = Pair(null, null)

/** Now and next programme. [list] is sorted by start (EpgRepo sorts it), so binary search. */
internal fun nowNext(list: List<Programme>?, at: Long): Pair<Programme?, Programme?> {
    if (list.isNullOrEmpty()) return NO_PROGRAMMES
    var lo = 0
    var hi = list.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (list[mid].stop <= at) lo = mid + 1 else hi = mid
    }
    val p = list.getOrNull(lo) ?: return NO_PROGRAMMES
    return if (at >= p.start) Pair(p, list.getOrNull(lo + 1)) else Pair(null, p)
}

// ---------------- groups & numbers ----------------

internal fun liveGroups(channels: List<CatalogItem>, showProvider: Boolean): List<String> {
    val auto = GenreClassifier.LIVE_GROUPS.filter { g -> channels.any { it.genres.firstOrNull() == g } }
    val provider = if (showProvider) channels.flatMap { it.categories }.distinct().sorted() else emptyList()
    return listOf(GROUP_FAVORITES, GROUP_ALL) + auto + provider.map { PROVIDER_PREFIX + it }
}

internal fun groupCounts(channels: List<CatalogItem>, favs: Set<String>, showProvider: Boolean): Map<String, Int> {
    // Plain get/put: HashMap.merge needs API 24 and minSdk is 22.
    val m = HashMap<String, Int>()
    m[GROUP_ALL] = channels.size
    m[GROUP_FAVORITES] = channels.count { it.key in favs }
    for (c in channels) {
        c.genres.firstOrNull()?.let { m[it] = (m[it] ?: 0) + 1 }
        if (showProvider) for (cat in c.categories.distinct()) {
            val k = PROVIDER_PREFIX + cat
            m[k] = (m[k] ?: 0) + 1
        }
    }
    return m
}

internal fun groupLabel(g: String): String = when {
    g == GROUP_FAVORITES -> "♥  Favorites"
    g.startsWith(PROVIDER_PREFIX) -> g.removePrefix(PROVIDER_PREFIX)
    else -> g
}

internal fun filterGroup(channels: List<CatalogItem>, favs: Set<String>, g: String): List<CatalogItem> = when {
    g == GROUP_FAVORITES -> channels.filter { it.key in favs }
    g == GROUP_ALL -> channels
    g.startsWith(PROVIDER_PREFIX) -> g.removePrefix(PROVIDER_PREFIX).let { c -> channels.filter { c in it.categories } }
    else -> channels.filter { it.genres.firstOrNull() == g }
}

/** Provider numbers when the playlist has them, otherwise 1..n in playlist order (like TiviMate). */
internal fun channelNumbers(channels: List<CatalogItem>): Map<String, Int> {
    val numbered = channels.any { it.number != null }
    val m = HashMap<String, Int>(channels.size * 2)
    channels.forEachIndexed { i, c ->
        val n = if (numbered) c.number else i + 1
        if (n != null) m[c.key] = n
    }
    return m
}

internal fun numbersToChannels(channels: List<CatalogItem>, numbers: Map<String, Int>): Map<Int, CatalogItem> {
    val m = HashMap<Int, CatalogItem>(channels.size * 2)
    for (c in channels) {
        val n = numbers[c.key] ?: continue
        if (!m.containsKey(n)) m[n] = c
    }
    return m
}

internal fun initialIndexFor(list: List<CatalogItem>, key: String?): Int {
    if (key == null) return 0
    val i = list.indexOfFirst { it.key == key }
    return (i - 2).coerceAtLeast(0)
}

private fun digitOf(code: Int): Int = when (code) {
    in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9 -> code - AndroidKeyEvent.KEYCODE_0
    in AndroidKeyEvent.KEYCODE_NUMPAD_0..AndroidKeyEvent.KEYCODE_NUMPAD_9 -> code - AndroidKeyEvent.KEYCODE_NUMPAD_0
    else -> -1
}

private fun isOk(code: Int) =
    code == AndroidKeyEvent.KEYCODE_DPAD_CENTER || code == AndroidKeyEvent.KEYCODE_ENTER || code == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER

// ---------------- controller ----------------

/**
 * State and actions of the Live TV screen. Compose state lives here so the big composable only
 * recomposes for what it actually reads (the preview reads [focused]; the list doesn't).
 */
@Stable
internal class LiveController(private val vm: AppViewModel) {
    var group by mutableStateOf(LiveMemory.group)
        private set
    /** Channel key the list should move focus to (number jump, group OK, Back from full screen). */
    var pendingFocus by mutableStateOf(LiveMemory.takeRestore())
    var typed by mutableStateOf("")
        private set
    var actionsFor by mutableStateOf<CatalogItem?>(null)
    /** Channel under the list focus; the preview follows it (debounced). */
    var focused by mutableStateOf<CatalogItem?>(null)
    /** Channel the preview player is on. */
    var previewKey by mutableStateOf<String?>(null)
    var pane by mutableStateOf(Pane.NONE)

    /** Set by the preview pane so we can stop it before full screen starts (frees the decoder/connection). */
    var previewPlayer: Player? = null

    // Latest data from composition (written in SideEffect).
    var channels: List<CatalogItem> = emptyList()
    var favs: Set<String> = emptySet()
    var shown: List<CatalogItem> = emptyList()
    var byNumber: Map<Int, CatalogItem> = emptyMap()

    private var armedKey = -1

    fun selectGroup(g: String, enterList: Boolean) {
        if (g != group) {
            group = g
            LiveMemory.group = g
        }
        if (enterList) {
            val list = filterGroup(channels, favs, g)
            pendingFocus = (list.firstOrNull { it.key == LiveMemory.focusKey } ?: list.firstOrNull())?.key
        }
    }

    fun onChannelFocused(ch: CatalogItem) {
        focused = ch
        LiveMemory.focusKey = ch.key
    }

    fun openActions(ch: CatalogItem) { actionsFor = ch }

    fun play(ch: CatalogItem) {
        val zap = if (shown.any { it.key == ch.key }) shown else channels
        LiveMemory.onPlay(ch.key)
        runCatching { previewPlayer?.stop() }
        vm.playLive(ch, zap)
    }

    fun previousChannel(): CatalogItem? {
        val k = LiveMemory.previous ?: return null
        return channels.firstOrNull { it.key == k }
    }

    fun recall() {
        val ch = previousChannel()
        if (ch == null) vm.say("No previous channel yet") else play(ch)
    }

    fun typeDigit(d: Int) {
        if (typed.isEmpty() && d == 0) { recall(); return }
        if (typed.length < 5) typed += d.toString()
    }

    fun commitNumber(andPlay: Boolean) {
        val n = typed.toIntOrNull()
        typed = ""
        if (n == null) return
        val ch = byNumber[n]
        if (ch == null) { vm.say("No channel $n"); return }
        if (andPlay) { play(ch); return }
        if (shown.none { it.key == ch.key }) selectGroup(GROUP_ALL, enterList = false)
        focused = ch
        LiveMemory.focusKey = ch.key
        pendingFocus = ch.key
    }

    /** Where focus goes when it enters the channel list: the remembered channel, else the first visible row. */
    fun channelEnter(registry: FocusRegistry, list: LazyListState): FocusRequester {
        registry[LiveMemory.focusKey]?.let { return it }
        val first = list.layoutInfo.visibleItemsInfo.firstOrNull()?.key as? String
        return registry[first] ?: FocusRequester.Default
    }

    /**
     * Remote keys for the whole Live screen (preview pass, before rows see them):
     * digits = jump to channel number, 0 / LAST_CHANNEL = previous channel,
     * OK while typing = play that number now, Back while typing = erase, Menu = channel options.
     * Actions fire on key-up and the matching key-down is swallowed, so nothing leaks to the row
     * underneath or to the player screen that may replace us.
     */
    fun onKey(e: KeyEvent): Boolean {
        val ne = e.nativeKeyEvent
        val code = ne.keyCode
        val down = e.type == KeyEventType.KeyDown
        val up = e.type == KeyEventType.KeyUp

        val digit = digitOf(code)
        if (digit >= 0) {
            if (up) typeDigit(digit)
            return true
        }
        if (code == AndroidKeyEvent.KEYCODE_LAST_CHANNEL) {
            if (up) recall()
            return true
        }
        if (down) {
            if (armedKey == code) return true
            val wants = (isOk(code) && typed.isNotEmpty()) ||
                ((code == AndroidKeyEvent.KEYCODE_BACK || code == AndroidKeyEvent.KEYCODE_DEL) && typed.isNotEmpty()) ||
                (code == AndroidKeyEvent.KEYCODE_MENU && pane == Pane.CHANNELS && focused != null)
            if (wants) { armedKey = code; return true }
            return false
        }
        if (up && armedKey == code) {
            armedKey = -1
            when {
                isOk(code) -> commitNumber(andPlay = true)
                code == AndroidKeyEvent.KEYCODE_MENU -> focused?.let { actionsFor = it }
                else -> typed = typed.dropLast(1)
            }
            return true
        }
        return false
    }
}
