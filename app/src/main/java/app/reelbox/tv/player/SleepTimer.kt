package app.reelbox.tv.player

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue

/**
 * Sleep timer for the full-screen player (options panel → "Sleep timer"). Kept for the whole app, so it
 * carries on across channel changes and from one film to the next. When it runs out the player stops
 * and lets the screen go to sleep; OK starts playback again.
 */
internal object SleepTimer {
    /** Choices offered, in minutes; 0 = off. */
    val STEPS = listOf(0, 15, 30, 45, 60, 90, 120)

    /** Minutes it was set to (0 = off). */
    var minutes by mutableIntStateOf(0)
        private set

    /** [SystemClock.elapsedRealtime] at which playback stops; 0 = off. */
    var deadline by mutableLongStateOf(0L)
        private set

    fun set(min: Int) {
        minutes = min.coerceAtLeast(0)
        deadline = if (min <= 0) 0L else SystemClock.elapsedRealtime() + min * 60_000L
    }

    /** Next choice after the current one (… → 120 → off). */
    fun cycle() {
        val i = STEPS.indexOf(minutes)
        set(STEPS[(if (i < 0) 0 else i + 1) % STEPS.size])
    }

    /** Milliseconds left, or -1 when off. */
    fun remainingMs(): Long = if (deadline == 0L) -1L else (deadline - SystemClock.elapsedRealtime())

    fun label(): String {
        val left = remainingMs()
        return when {
            left < 0 && deadline == 0L -> "Sleep timer: Off"
            else -> "Sleep timer: $minutes min  (${((left.coerceAtLeast(0) + 59_999) / 60_000)} min left)"
        }
    }
}
