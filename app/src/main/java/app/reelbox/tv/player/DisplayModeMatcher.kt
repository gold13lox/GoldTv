package app.reelbox.tv.player

import android.app.Activity
import android.os.Build
import android.view.Display
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Frame-rate matching by display mode: asks the TV for a refresh rate that is a whole multiple of
 * the video's frame rate (25 fps → 50 Hz, 23.976 → 23.976/24 Hz, 30 → 60 Hz), same resolution as now.
 * Fire TV and Android TV honour `preferredDisplayModeId` (API 23+). Older devices: no-op.
 * The TV may blank for a second while it switches, which is why this is behind a setting.
 */
object DisplayModeMatcher {
    private var original: Int? = null

    /** Returns true if a mode switch was requested. */
    fun match(activity: Activity, fps: Float): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || fps <= 1f) return false
        return runCatching {
            @Suppress("DEPRECATION")
            val display: Display = activity.windowManager.defaultDisplay
            val current = display.mode
            val best = display.supportedModes
                .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
                .filter { m ->
                    val ratio = m.refreshRate / fps
                    val k = ratio.roundToInt()
                    k >= 1 && abs(ratio - k) < 0.01f
                }
                // Prefer the highest matching rate up to ~60 Hz (50 Hz over 25 Hz keeps menus smooth).
                .sortedWith(compareBy<Display.Mode> { if (it.refreshRate > 61f) 1 else 0 }.thenByDescending { it.refreshRate })
                .firstOrNull()
                ?: return@runCatching false
            if (best.modeId == current.modeId) return@runCatching false
            val lp = activity.window.attributes
            if (original == null) original = lp.preferredDisplayModeId
            lp.preferredDisplayModeId = best.modeId
            activity.window.attributes = lp
            true
        }.getOrDefault(false)
    }

    /** Give the display back its normal mode (call when leaving the player). */
    fun restore(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val o = original ?: return
        original = null
        runCatching {
            val lp = activity.window.attributes
            lp.preferredDisplayModeId = o
            activity.window.attributes = lp
        }
    }
}
