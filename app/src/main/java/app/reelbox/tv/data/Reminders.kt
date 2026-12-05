package app.reelbox.tv.data

import app.reelbox.tv.Graph
import kotlinx.serialization.Serializable

/** "Remind me" for a programme that hasn't started yet (set from the TV guide or search). */
@Serializable
data class Reminder(
    val channelKey: String,
    val channelTitle: String,
    val title: String,
    val start: Long,
    val stop: Long = 0,
)

/**
 * Reminders live in the settings file. They pop up inside GoldTv (main screens and the player) a
 * minute before the programme starts; they can't wake the TV or show while the app is closed.
 */
object Reminders {
    /** Shown this long before the start. */
    const val LEAD_MS = 60_000L
    /** A reminder nobody saw is dropped this long after the start (or at the programme's end, if later). */
    private const val STALE_MS = 15 * 60_000L

    fun list(): List<Reminder> = Graph.store.state.value.settings.reminders

    fun has(channelKey: String, start: Long): Boolean = list().any { it.channelKey == channelKey && it.start == start }

    /** Sets or removes the reminder; true when it is set afterwards. */
    fun toggle(ch: CatalogItem, pr: Programme): Boolean {
        val on = !has(ch.key, pr.start)
        Graph.store.updateSettings { s ->
            val rest = s.reminders.filterNot { it.channelKey == ch.key && it.start == pr.start }
            s.copy(reminders = if (on) (rest + Reminder(ch.key, ch.title, pr.title, pr.start, pr.stop)).sortedBy { it.start } else rest)
        }
        return on
    }

    fun remove(r: Reminder) = Graph.store.updateSettings { s -> s.copy(reminders = s.reminders - r) }

    fun isStale(r: Reminder, now: Long): Boolean = now > maxOf(r.stop, r.start + STALE_MS)

    /** Drops reminders whose programme is over. */
    fun prune(now: Long) {
        if (list().any { isStale(it, now) }) Graph.store.updateSettings { s -> s.copy(reminders = s.reminders.filterNot { isStale(it, now) }) }
    }
}
