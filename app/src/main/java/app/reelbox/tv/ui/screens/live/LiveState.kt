package app.reelbox.tv.ui.screens.live

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.media3.common.Player
import app.reelbox.tv.Graph
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.player.LiveHandoff
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.Screen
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

/** List key of the "Show hidden channels" row (can't clash with channel keys). */
internal const val HIDDEN_TOGGLE_KEY = "\u0000hidden-toggle"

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

    /** [handedKey]: channel coming back still playing from full screen (may differ after zapping there). */
    fun takeRestore(handedKey: String? = null): String? = if (restoreFocus) {
        if (handedKey != null) onPlay(handedKey) // focus, and "previous channel", follow a zap made full screen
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

// Groups, counts and channel numbers live in LiveLists.kt (pure Kotlin, no Compose).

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
    /** Group under the focus in the groups pane; selected after a short dwell. */
    var focusedGroup by mutableStateOf<String?>(null)
    /** Channel key the list should move focus to (number jump, group OK, Back from full screen). */
    var pendingFocus by mutableStateOf(LiveMemory.takeRestore(LiveHandoff.channelKey))
    var typed by mutableStateOf("")
        private set
    var actionsFor by mutableStateOf<CatalogItem?>(null)
    /** Group whose "Check this group" dialog is open (hold OK / Menu on a group). */
    var groupActionsFor by mutableStateOf<String?>(null)
    /** "Show hidden channels" row switched on: offline channels are listed (dimmed) instead of hidden. */
    var showHidden by mutableStateOf(false)
    /** Bumped to make the preview pick up its channel again (after a group check stopped it). */
    var previewNonce by mutableIntStateOf(0)
    /** Channel under the list focus; the preview follows it (debounced). */
    var focused by mutableStateOf<CatalogItem?>(null)
    /** Channel the preview player is on. */
    var previewKey by mutableStateOf<String?>(null)
    /** Channel picked with OK for the preview (moving over channels never starts one). */
    var previewTarget by mutableStateOf<CatalogItem?>(null)
    /** Channel whose preview starts without the dwell delay (number jump, back from full screen). */
    var instantKey: String? = pendingFocus
    var pane by mutableStateOf(Pane.NONE)
    /** Last channel row that gained focus (plain field: only checked by the focus-restore loop). */
    var rowFocusKey: String? = null

    /** Set by the preview pane so we can stop it before full screen starts (frees the decoder/connection). */
    var previewPlayer: Player? = null
    /** Moves focus one pane to the left (set from composition, uses the FocusManager). */
    var moveLeft: () -> Unit = {}

    // Latest data from composition (written in SideEffect).
    var channels: List<CatalogItem> = emptyList()
    var favs: Set<String> = emptySet()
    var shown: List<CatalogItem> = emptyList()
    var byNumber: Map<Int, CatalogItem> = emptyMap()
    /** Smart network order (key → position), empty unless the ⇅ Order is "Provider". */
    var smart: Map<String, Int> = emptyMap()
    /** Settings → "Hide channels that don't work". */
    var hideDead: Boolean = false

    private var armedKey = -1
    private var armedWhileTyping = false
    private var armedPane = Pane.NONE

    /** Channels hidden from lists right now (offline, setting on, "show hidden" off). */
    fun hiddenNow(): Set<String> = if (hideDead && !showHidden) Graph.health.dead.value else emptySet()

    /** Country opened with OK in the groups list (its News/Sports/… sections show underneath). */
    var expandedCountry by mutableStateOf(countryOf(LiveMemory.group))

    /** The section opened into its networks inside the open country ("Sports" → TSN, Sportsnet…; "News" → CBC, CNN…). */
    var openSection by mutableStateOf(if (isSportGroup(LiveMemory.group)) sectionOf(LiveMemory.group) else null)

    /** OK on "Sports" or "News": show its networks underneath (and its channels), or fold them away again. */
    fun toggleSports(g: String) {
        val s = sectionOf(g)
        openSection = if (openSection == s) null else s
        selectGroup(g, enterList = false)
    }

    /** OK on a country: open it (show its sections) or close it again. */
    fun toggleCountry(g: String) {
        val c = countryOf(g) ?: return
        if (expandedCountry == c) {
            expandedCountry = null
            selectGroup(countryGroup(c), enterList = false)
        } else {
            expandedCountry = c
            selectGroup(g, enterList = false)
        }
    }

    fun selectGroup(g: String, enterList: Boolean) {
        if (g != group) {
            group = g
            LiveMemory.group = g
        }
        if (enterList) {
            val list = applyHidden(filterGroup(channels, favs, g, smart), g, hiddenNow())
            pendingFocus = (list.firstOrNull { it.key == LiveMemory.focusKey } ?: list.firstOrNull())?.key
        }
    }

    fun onChannelFocused(ch: CatalogItem) {
        focused = ch
        rowFocusKey = ch.key
        LiveMemory.focusKey = ch.key
    }

    fun openActions(ch: CatalogItem) { actionsFor = ch }

    /** TiviMate-style OK: first press plays the channel in the preview, a second press goes full screen. */
    fun choose(ch: CatalogItem) {
        if (previewKey == ch.key || previewTarget?.key == ch.key) play(ch)
        else previewTarget = ch
    }

    /** Full screen through the normal (VPN-gated) play path; zapping follows the visible list. */
    fun play(ch: CatalogItem) {
        val zap = if (shown.any { it.key == ch.key }) shown else channels
        vm.playLive(ch, zap)
        if (vm.current is Screen.Player) {
            LiveMemory.onPlay(ch.key)
            runCatching { previewPlayer?.stop() }
        }
    }

    private fun recall() {
        val k = LiveMemory.previous
        val ch = if (k == null) null else channels.firstOrNull { it.key == k }
        if (ch == null) vm.say("No previous channel yet") else play(ch)
    }

    private fun typeDigit(d: Int) {
        if (typed.isEmpty() && d == 0) { recall(); return }
        if (typed.length < 5) typed += d.toString()
    }

    /** Typed number: jump the list (and the preview) to it, or play it full screen. */
    fun commitNumber(andPlay: Boolean) {
        val n = typed.toIntOrNull()
        typed = ""
        if (n == null) return
        val ch = byNumber[n]
        if (ch == null) { vm.say("No channel $n"); return }
        if (andPlay) { play(ch); return }
        if (ch.key in hiddenNow()) {
            showHidden = true
            vm.say("Channel $n is marked offline – showing hidden channels")
        }
        if (shown.none { it.key == ch.key }) selectGroup(GROUP_ALL, enterList = false)
        focused = ch
        LiveMemory.focusKey = ch.key
        instantKey = ch.key
        pendingFocus = ch.key
    }

    /**
     * Wrap-around in the channel list: Up on the first channel jumps to the last, Down on the last row
     * (the "Show hidden channels" row when there is one) jumps to the first. Only a fresh press wraps;
     * holding the key stops at the end. Left/Right are never touched.
     */
    fun wrapChannels(e: KeyEvent, list: List<CatalogItem>, hasToggleRow: Boolean): Boolean {
        if (e.type != KeyEventType.KeyDown || list.isEmpty()) return false
        val up = e.key == Key.DirectionUp
        val down = e.key == Key.DirectionDown
        if (!up && !down) return false
        val cur = rowFocusKey ?: return false
        val atTop = up && cur == list.first().key
        val atBottom = down && cur == (if (hasToggleRow) HIDDEN_TOGGLE_KEY else list.last().key)
        if (!atTop && !atBottom) return false
        if (e.nativeKeyEvent.repeatCount > 0) return true
        pendingFocus = if (atTop) list.last().key else list.first().key
        return true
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
     * OK while typing = play that number now, Back while typing = erase, Menu = channel options,
     * Back otherwise = one pane to the left (channels → groups → menu).
     * Actions fire on key-up and the matching key-down is swallowed, so nothing leaks to the row
     * underneath or to the player screen that may replace us.
     */
    fun onKey(e: KeyEvent): Boolean {
        val code = e.nativeKeyEvent.keyCode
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
            if (armedKey == code) return true // auto-repeat of a key we own
            val typing = typed.isNotEmpty()
            val wants = (isOk(code) && typing) ||
                (code == AndroidKeyEvent.KEYCODE_DEL && typing) ||
                (code == AndroidKeyEvent.KEYCODE_BACK && (typing || pane != Pane.NONE)) ||
                (code == AndroidKeyEvent.KEYCODE_MENU && pane == Pane.CHANNELS && focused != null) ||
                (code == AndroidKeyEvent.KEYCODE_MENU && pane == Pane.GROUPS && focusedGroup != null)
            if (wants) { armedKey = code; armedWhileTyping = typing; armedPane = pane; return true }
            return false
        }
        if (up && armedKey == code) {
            armedKey = -1
            when {
                isOk(code) -> commitNumber(andPlay = true)
                code == AndroidKeyEvent.KEYCODE_MENU && armedPane == Pane.GROUPS -> focusedGroup?.let { groupActionsFor = it }
                code == AndroidKeyEvent.KEYCODE_MENU -> focused?.let { actionsFor = it }
                armedWhileTyping -> typed = typed.dropLast(1)
                code == AndroidKeyEvent.KEYCODE_BACK -> moveLeft()
            }
            return true
        }
        return false
    }
}
