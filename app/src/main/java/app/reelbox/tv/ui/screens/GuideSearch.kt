package app.reelbox.tv.ui.screens

import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.Programme

/** Search over programme titles in the TV guide ("hockey", "news at six"): what's on now or starting soon. */
internal object GuideSearch {
    class Hit(val channel: CatalogItem, val programme: Programme, val english: Boolean)

    private const val HORIZON_MS = 24 * 3_600_000L
    /** Enough to pick the soonest from; stops a very common word from walking the whole guide into memory. */
    private const val MAX_RAW = 600

    /**
     * Programmes whose title contains [query], on now or starting within a day: on-now first, then by
     * start time, English-language channels first inside each. Runs on a background thread (it walks the
     * whole guide, a few million comparisons at most).
     */
    fun find(
        query: String,
        guide: Map<String, List<Programme>>,
        byKey: Map<String, CatalogItem>,
        now: Long,
        allowed: (CatalogItem) -> Boolean,
        isEnglish: (CatalogItem) -> Boolean,
        limit: Int = 40,
    ): List<Hit> {
        val q = query.trim()
        if (q.length < 3 || guide.isEmpty()) return emptyList()
        val until = now + HORIZON_MS
        val raw = ArrayList<Hit>()
        for ((key, list) in guide) {
            if (raw.size >= MAX_RAW) break
            // First programme that hasn't ended (lists are sorted by time).
            var lo = 0
            var hi = list.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (list[mid].stop <= now) lo = mid + 1 else hi = mid
            }
            var channel: CatalogItem? = null
            var i = lo
            while (i < list.size) {
                val pr = list[i++]
                if (pr.start > until) break
                if (!pr.title.contains(q, ignoreCase = true)) continue
                val ch = channel ?: (byKey[key]?.takeIf(allowed) ?: break).also { channel = it }
                raw += Hit(ch, pr, isEnglish(ch))
            }
        }
        return raw.sortedWith(
            compareBy<Hit>({ if (it.programme.start <= now) 0 else 1 }, { if (it.english) 0 else 1 }, { it.programme.start }),
        ).take(limit)
    }

    /**
     * Search results with the English-language ones first. Results arrive best match first; a title
     * that contains the words as typed still beats a loose (typo-tolerant) match in any language, so
     * searching for a foreign title by name still finds it at the top. [simple] is the lower-case,
     * punctuation-free form used for matching.
     */
    fun <T> englishFirst(items: List<T>, query: String, simple: (String) -> String, title: (T) -> String, isEnglish: (T) -> Boolean): List<T> {
        val q = simple(query)
        if (q.isEmpty() || items.size < 2) return items
        // sortedBy is stable: the match order is kept inside each of the four bands.
        return items.sortedBy { item ->
            val direct = simple(title(item)).contains(q)
            (if (direct) 0 else 2) + (if (isEnglish(item)) 0 else 1)
        }
    }
}
