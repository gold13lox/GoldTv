package app.reelbox.tv.data

import app.reelbox.tv.Graph
import java.util.Calendar

/** Which channels / programmes can be played back from the provider's archive (Xtream timeshift). */
object Catchup {
    private const val DAY_MS = 86_400_000L

    /** Same rule as [app.reelbox.tv.ui.AppViewModel.playCatchup]: Xtream login, a stream id and an archive. */
    fun supported(ch: CatalogItem): Boolean =
        ch.archiveDays > 0 &&
            ch.variants.any { it.streamId != null } &&
            runCatching { Graph.store.state.value.source?.type == SourceType.XTREAM }.getOrDefault(false)

    /** Oldest moment the provider still keeps for this channel. */
    fun windowStart(ch: CatalogItem, now: Long): Long = now - ch.archiveDays * DAY_MS

    /** A programme that has started and is still inside the archive window. */
    fun playable(ch: CatalogItem, p: Programme, now: Long): Boolean =
        supported(ch) && p.start < now && p.start >= windowStart(ch, now)

    /**
     * Finished programmes of "earlier today" (at least the last 6 hours, so it isn't empty just after
     * midnight), newest first, limited to the archive window.
     */
    fun earlierToday(ch: CatalogItem, now: Long): List<Programme> {
        if (!supported(ch)) return emptyList()
        val midnight = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val from = maxOf(minOf(midnight, now - 6 * 3_600_000L), windowStart(ch, now))
        return Graph.epg.programmesBetween(ch.key, from, now)
            .filter { it.stop <= now && it.start >= from }
            .sortedByDescending { it.start }
    }
}
