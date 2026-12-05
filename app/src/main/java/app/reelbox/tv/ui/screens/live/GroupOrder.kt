package app.reelbox.tv.ui.screens.live

/**
 * Order of the Live TV groups list and of the Favorites group. Pure functions (no Android, no
 * Compose), so they can be unit-tested; everything that knows how group names are encoded is passed in.
 *
 * The list always starts Favorites, Recent, All, then the English-speaking countries the owner
 * watches (Canada, United States, United Kingdom, Ireland, Australia, New Zealand), then every other
 * country in the provider's order, with "Other" last. Groups in another language never sit above those.
 */
internal object GroupOrder {
    val ENGLISH_COUNTRIES = listOf("Canada", "United States", "United Kingdom", "Ireland", "Australia", "New Zealand")
    private const val OTHER = "Other"

    fun countryRank(country: String?): Int {
        if (country == null) return 500
        val i = ENGLISH_COUNTRIES.indexOf(country)
        return when {
            i >= 0 -> i
            country == OTHER -> 1000
            else -> 100
        }
    }

    /**
     * [groups]: the flat list as built for the screen (a country row is followed by its section and
     * sport rows while it is open). Returns the same rows in display order, with [recent] added after
     * [favorites] when [withRecent]. Rows under a country stay under it, in their own order.
     *
     * [isCountry] = row is a country; [countryOf] = country of a country/section/sport row, null for
     * anything else; [isForeign] = an extra (provider) category in a language other than English.
     */
    fun arrange(
        groups: List<String>,
        favorites: String,
        all: String,
        recent: String,
        withRecent: Boolean,
        isCountry: (String) -> Boolean,
        countryOf: (String) -> String?,
        isForeign: (String) -> Boolean,
    ): List<String> {
        val head = ArrayList<String>(3)
        val plain = ArrayList<String>()
        val blocks = ArrayList<ArrayList<String>>()
        for (g in groups) {
            when {
                g == recent -> Unit // added below, exactly once
                g == favorites || g == all -> head += g
                isCountry(g) -> blocks += arrayListOf(g)
                countryOf(g) != null && blocks.isNotEmpty() -> blocks.last() += g
                else -> plain += g
            }
        }
        val out = ArrayList<String>(groups.size + 1)
        if (favorites in head) out += favorites
        if (withRecent) out += recent
        if (all in head) out += all
        // sortedBy is stable: the provider's order is kept inside each rank.
        blocks.sortedBy { countryRank(countryOf(it[0])) }.forEach { out += it }
        out += plain.sortedBy { if (isForeign(it)) 1 else 0 }
        return out
    }

    const val TO_TOP = Int.MIN_VALUE

    /**
     * [order] with [key] moved one place up ([dir] = -1), down (+1) or to the top ([TO_TOP]) among
     * its peers. Entries that aren't peers (favourite movies in the same set as favourite channels)
     * keep their places.
     */
    fun moved(order: List<String>, key: String, dir: Int, isPeer: (String) -> Boolean): List<String> {
        val i = order.indexOf(key)
        if (i < 0) return order
        val out = order.toMutableList()
        if (dir == TO_TOP) {
            val first = out.indexOfFirst(isPeer)
            if (first < 0 || first >= i) return order
            out.removeAt(i)
            out.add(first, key)
            return out
        }
        val step = if (dir < 0) -1 else 1
        var j = i + step
        while (j in out.indices && !isPeer(out[j])) j += step
        if (j !in out.indices) return order
        out[i] = out[j]
        out[j] = key
        return out
    }

    /** Recently watched list with [key] put first (no duplicates, at most [max]). */
    fun pushed(list: List<String>, key: String, max: Int): List<String> {
        if (list.firstOrNull() == key) return list
        val out = ArrayList<String>(minOf(list.size + 1, max))
        out += key
        for (k in list) {
            if (out.size >= max) break
            if (k != key) out += k
        }
        return out
    }
}
