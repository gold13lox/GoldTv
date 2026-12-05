package app.reelbox.tv.ui.screens.live

import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.GenreClassifier

// Live TV groups and channel numbers. Pure Kotlin (no Compose), so it can be compiled and tested on any JVM.

internal const val GROUP_FAVORITES = "Favorites"
internal const val GROUP_ALL = "All"
private const val PROVIDER_PREFIX = "› "

// ---- by country (TiviMate-style): "◉ Canada", with its sub-categories under it while selected ----
private const val COUNTRY_PREFIX = "◉ "
private const val SUB_PREFIX = "◦ "
private const val SUB_SEP = " › "
private const val SPORT_PREFIX = "· "

internal fun countryGroup(country: String) = COUNTRY_PREFIX + country
internal fun isCountryGroup(g: String) = g.startsWith(COUNTRY_PREFIX)
internal fun countryOf(group: String): String? = when {
    group.startsWith(COUNTRY_PREFIX) -> group.removePrefix(COUNTRY_PREFIX)
    group.startsWith(SUB_PREFIX) -> group.removePrefix(SUB_PREFIX).substringBefore(SUB_SEP)
    group.startsWith(SPORT_PREFIX) -> group.removePrefix(SPORT_PREFIX).substringBefore(SUB_SEP)
    else -> null
}

private fun subGroup(country: String, sub: String) = SUB_PREFIX + country + SUB_SEP + sub
private fun sportGroup(country: String, sub: String, sport: String) = SPORT_PREFIX + country + SUB_SEP + sub + SUB_SEP + sport

/** The section a section row or a network row belongs to ("News", "Sports"…), else null. */
internal fun sectionOf(g: String): String? = when {
    g.startsWith(SUB_PREFIX) -> g.substringAfter(SUB_SEP)
    g.startsWith(SPORT_PREFIX) -> g.substringAfter(SUB_SEP).substringBefore(SUB_SEP)
    else -> null
}

/** True for a group opened into Hockey / Basketball… (remembered across visits to the Live tab). */
internal fun isSportGroup(g: String) = g.startsWith(SPORT_PREFIX)

/**
 * Ready-made groups for ONE prepared channel list: every country / section / sport / type / provider
 * folder with its channels already filtered and in display order, their counts, and the channel numbers.
 *
 * Built once in the background (see [LivePrep.build]). The Live TV screen used to filter, count and sort
 * the whole playlist on the main thread every time it opened or the selected group changed, which froze
 * a Fire TV Stick for a moment on each step with a big playlist; with this it only looks things up.
 */
internal class LiveLists private constructor(
    val channels: List<CatalogItem>,
    val countries: List<String>,
    private val subsByCountry: Map<String, List<String>>,
    private val sportsByCountry: Map<String, List<String>>,
    /** Group id (as built by [countryGroup] etc., or a type / provider group) → its channels in display order. */
    private val groups: Map<String, List<CatalogItem>>,
    private val countryCounts: Map<String, Int>,
    private val typeCounts: Map<String, Int>,
    private val typeGroups: List<String>,
    private val providerGroups: List<String>,
    /** key → index in [channels]. */
    private val position: Map<String, Int>,
    val numbers: Map<String, Int>,
    val byNumber: Map<Int, CatalogItem>,
) {
    val hasCountries: Boolean get() = countries.size >= 2

    fun subs(country: String): List<String> = subsByCountry[country] ?: emptyList()
    /** Networks inside [country]'s News or Sports section ([sub]). */
    fun sports(country: String, sub: String): List<String> = sportsByCountry[country + SUB_SEP + sub] ?: emptyList()

    /** Channels of group [g] (not Favorites / All), or an empty list. */
    fun group(g: String): List<CatalogItem> = groups[g] ?: emptyList()

    /** Favourite channels in list order. */
    fun favorites(favs: Set<String>): List<CatalogItem> {
        if (favs.isEmpty()) return emptyList()
        val at = ArrayList<Int>(favs.size)
        for (k in favs) position[k]?.let { at += it }
        at.sort()
        return at.map { channels[it] }
    }

    fun favoriteCount(favs: Set<String>): Int = favs.count { it in position }

    fun typeGroupList(showProvider: Boolean): List<String> =
        listOf(GROUP_FAVORITES, GROUP_ALL) + typeGroups + if (showProvider) providerGroups else emptyList()

    fun counts(favs: Set<String>, byCountry: Boolean): Map<String, Int> {
        val src = if (byCountry) countryCounts else typeCounts
        val m = HashMap<String, Int>(src)
        m[GROUP_ALL] = channels.size
        m[GROUP_FAVORITES] = favoriteCount(favs)
        return m
    }

    companion object {
        // The last few built lists by identity: the prepared list plus the one being replaced.
        private val recent = ArrayList<LiveLists>(3)

        /** The ready-made groups for exactly this list object, if it was prepared. Never blocks for long. */
        fun of(channels: List<CatalogItem>): LiveLists? {
            LivePrep.lastLists()?.let { if (it.channels === channels) return it }
            synchronized(recent) {
                for (l in recent) if (l.channels === channels) return l
            }
            return null
        }

        private fun remember(l: LiveLists) {
            synchronized(recent) {
                recent.removeAll { it.channels === l.channels }
                recent.add(0, l)
                while (recent.size > 3) recent.removeAt(recent.size - 1)
            }
        }

        /**
         * [places] = key → country / type / sport ([LiveIndex.places]); [smart] = key → smart position,
         * empty when the list is already in the wanted order (Number / A–Z).
         */
        fun build(channels: List<CatalogItem>, places: Map<String, Countries.Place>, smart: Map<String, Int>): LiveLists {
            val n = channels.size
            val position = HashMap<String, Int>(n * 4 / 3 + 16)
            val found = LinkedHashSet<String>()
            var other = false
            val byCountry = HashMap<String, ArrayList<CatalogItem>>()
            val bySub = HashMap<String, HashMap<String, ArrayList<CatalogItem>>>()
            val bySport = HashMap<String, HashMap<String, ArrayList<CatalogItem>>>()
            val byType = HashMap<String, ArrayList<CatalogItem>>()
            val byProvider = HashMap<String, ArrayList<CatalogItem>>()

            val numbered = channels.any { it.number != null }
            val numbers = HashMap<String, Int>(n * 4 / 3 + 16)
            val byNumber = HashMap<Int, CatalogItem>(n * 4 / 3 + 16)

            for (i in 0 until n) {
                val c = channels[i]
                position[c.key] = i
                val num = if (numbered) c.number else i + 1
                if (num != null) {
                    numbers[c.key] = num
                    if (!byNumber.containsKey(num)) byNumber[num] = c
                }
                c.genres.firstOrNull()?.let { g -> byType.getOrPut(g) { ArrayList() } += c }
                val cats = c.categories
                for (j in cats.indices) {
                    val cat = cats[j]
                    // A folder listed twice on one channel counts once.
                    var seen = false
                    for (k in 0 until j) if (cats[k] == cat) { seen = true; break }
                    if (!seen) byProvider.getOrPut(cat) { ArrayList() } += c
                }
                val p = places[c.key] ?: continue
                if (p.country == Countries.OTHER) other = true else found += p.country
                byCountry.getOrPut(p.country) { ArrayList() } += c
                bySub.getOrPut(p.country) { HashMap() }.getOrPut(p.sub) { ArrayList() } += c
                if (p.sport != null) bySport.getOrPut(p.country + SUB_SEP + p.sub) { HashMap() }.getOrPut(p.sport) { ArrayList() } += c
            }

            val ordered = Countries.orderCountries(found)
            val countries = if (other && ordered.isNotEmpty()) ordered + Countries.OTHER else ordered

            fun smartSorted(list: ArrayList<CatalogItem>): List<CatalogItem> {
                if (smart.isNotEmpty() && list.size > 1) list.sortWith { a, b ->
                    (smart[a.key] ?: Int.MAX_VALUE).compareTo(smart[b.key] ?: Int.MAX_VALUE)
                }
                list.trimToSize()
                return list
            }

            val groups = HashMap<String, List<CatalogItem>>()
            val countryCounts = HashMap<String, Int>()
            val subsByCountry = HashMap<String, List<String>>()
            val sportsByCountry = HashMap<String, List<String>>()
            for ((country, all) in byCountry) {
                val subMap = bySub[country] ?: HashMap()
                val subs = Countries.orderSubs(subMap.keys)
                subsByCountry[country] = subs
                for (s in subs) {
                    val list = smartSorted(subMap[s] ?: ArrayList())
                    groups[subGroup(country, s)] = list
                    countryCounts[subGroup(country, s)] = list.size
                }
                for (s in subs) {
                    val sportMap = bySport[country + SUB_SEP + s] ?: continue
                    val sports = Countries.orderSports(sportMap.keys)
                    sportsByCountry[country + SUB_SEP + s] = sports
                    for (sp in sports) {
                        val list = smartSorted(sportMap[sp] ?: ArrayList())
                        groups[sportGroup(country, s, sp)] = list
                        countryCounts[sportGroup(country, s, sp)] = list.size
                    }
                }
                // A whole country: its sections in section order (News, Sports, …), each in smart order;
                // in Number / A–Z order simply its channels in that order.
                val whole: List<CatalogItem> = if (smart.isEmpty()) all.also { it.trimToSize() } else {
                    val out = ArrayList<CatalogItem>(all.size)
                    for (s in subs) out.addAll(groups[subGroup(country, s)] ?: emptyList())
                    out
                }
                groups[countryGroup(country)] = whole
                countryCounts[countryGroup(country)] = whole.size
            }

            val typeCounts = HashMap<String, Int>()
            for ((g, list) in byType) {
                list.trimToSize()
                // A type group is looked up by its bare name; it can't clash with the prefixed group ids.
                if (!groups.containsKey(g)) groups[g] = list
                typeCounts[g] = list.size
            }
            for ((cat, list) in byProvider) {
                list.trimToSize()
                groups[PROVIDER_PREFIX + cat] = list
                typeCounts[PROVIDER_PREFIX + cat] = list.size
            }
            val typeGroups = GenreClassifier.LIVE_GROUPS.filter { byType.containsKey(it) }
            val providerGroups = byProvider.keys.sorted().map { PROVIDER_PREFIX + it }

            return LiveLists(
                channels, countries, subsByCountry, sportsByCountry, groups, countryCounts, typeCounts,
                typeGroups, providerGroups, position, numbers, byNumber,
            ).also { remember(it) }
        }
    }
}

/** True when the playlist's categories say which country channels are from. */
internal fun hasCountries(channels: List<CatalogItem>): Boolean =
    LiveLists.of(channels)?.hasCountries ?: (Countries.countries(channels).size >= 2)

/** A section that can open into a further level ("Sports" → TSN, Sportsnet…; "News" → CBC, CNN…). */
internal fun hasSportsLevel(g: String) = g.startsWith(SUB_PREFIX) && Countries.hasThird(g.substringAfter(SUB_SEP))

/** True when section row [g] really has networks to open into for this channel list. */
internal fun hasThirdLevel(channels: List<CatalogItem>, g: String): Boolean {
    if (!hasSportsLevel(g)) return false
    val country = countryOf(g) ?: return false
    val sub = g.substringAfter(SUB_SEP)
    return (LiveLists.of(channels)?.sports(country, sub) ?: Countries.sports(channels, country, sub)).isNotEmpty()
}
internal fun isSectionGroup(g: String) = g.startsWith(SUB_PREFIX)

internal fun countryGroups(channels: List<CatalogItem>, expanded: String?, openSection: String? = null): List<String> {
    val lists = LiveLists.of(channels)
    val out = ArrayList<String>()
    out += GROUP_FAVORITES
    out += GROUP_ALL
    for (c in lists?.countries ?: Countries.countries(channels)) {
        out += countryGroup(c)
        if (c == expanded) (lists?.subs(c) ?: Countries.subs(channels, c)).forEach { s ->
            out += subGroup(c, s)
            if (s == openSection && Countries.hasThird(s)) {
                (lists?.sports(c, s) ?: Countries.sports(channels, c, s)).forEach { sp -> out += sportGroup(c, s, sp) }
            }
        }
    }
    return out
}

private fun countryCounts(channels: List<CatalogItem>, favs: Set<String>, expanded: String?): Map<String, Int> {
    val idx = Countries.index(channels)
    val m = HashMap<String, Int>()
    m[GROUP_ALL] = channels.size
    m[GROUP_FAVORITES] = channels.count { it.key in favs }
    for (c in channels) {
        val p = idx[c.key] ?: continue
        val g = countryGroup(p.country)
        m[g] = (m[g] ?: 0) + 1
        if (p.country == expanded && p.sport != null) {
            val k = sportGroup(p.country, p.sub, p.sport)
            m[k] = (m[k] ?: 0) + 1
        }
        if (p.country == expanded && p.sub.isNotBlank()) {
            val k = subGroup(p.country, p.sub)
            m[k] = (m[k] ?: 0) + 1
        }
    }
    return m
}

internal fun liveGroups(
    channels: List<CatalogItem>, showProvider: Boolean, byCountry: Boolean = false, expanded: String? = null,
    openSection: String? = null,
): List<String> {
    if (byCountry && hasCountries(channels)) return countryGroups(channels, expanded, openSection)
    LiveLists.of(channels)?.let { return it.typeGroupList(showProvider) }
    val auto = GenreClassifier.LIVE_GROUPS.filter { g -> channels.any { it.genres.firstOrNull() == g } }
    val provider = if (showProvider) channels.flatMap { it.categories }.distinct().sorted() else emptyList()
    return listOf(GROUP_FAVORITES, GROUP_ALL) + auto + provider.map { PROVIDER_PREFIX + it }
}

/**
 * Number of channels per group. For a prepared list ([LiveLists]) this is a lookup and covers every
 * group; otherwise it counts, and in country mode only the [expanded] country's sections are included.
 */
internal fun groupCounts(
    channels: List<CatalogItem>, favs: Set<String>, showProvider: Boolean,
    byCountry: Boolean = false, expanded: String? = null,
): Map<String, Int> {
    val lists = LiveLists.of(channels)
    if (lists != null) return lists.counts(favs, byCountry && lists.hasCountries)
    if (byCountry && hasCountries(channels)) return countryCounts(channels, favs, expanded)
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
    g.startsWith(COUNTRY_PREFIX) -> g.removePrefix(COUNTRY_PREFIX).let { "${Countries.flag(it)}  $it" }
    g.startsWith(SUB_PREFIX) -> "   " + g.substringAfter(SUB_SEP) + if (hasSportsLevel(g)) " ▸" else ""
    g.startsWith(SPORT_PREFIX) -> "      " + g.substringAfterLast(SUB_SEP)
    g.startsWith(PROVIDER_PREFIX) -> g.removePrefix(PROVIDER_PREFIX)
    else -> g
}

/**
 * Channels of group [g]. [smart] (key → position, see [ChannelOrder.rankAll]) is given in the default
 * "provider" order: a country's sections are then grouped by network, English first; a whole country
 * lists its sections in section order (News, Sports, …), each in that smart order.
 *
 * For a prepared list ([LiveLists]) the groups are ready-made (already in that order) and this is a lookup.
 */
internal fun filterGroup(
    channels: List<CatalogItem>, favs: Set<String>, g: String, smart: Map<String, Int> = emptyMap(),
): List<CatalogItem> {
    if (g == GROUP_ALL) return channels
    val lists = LiveLists.of(channels)
    if (lists != null) return if (g == GROUP_FAVORITES) lists.favorites(favs) else lists.group(g)
    return when {
        g == GROUP_FAVORITES -> channels.filter { it.key in favs }
        g.startsWith(PROVIDER_PREFIX) -> g.removePrefix(PROVIDER_PREFIX).let { c -> channels.filter { c in it.categories } }
        g.startsWith(COUNTRY_PREFIX) -> {
            val idx = Countries.index(channels)
            val country = g.removePrefix(COUNTRY_PREFIX)
            val list = channels.filter { idx[it.key]?.country == country }
            if (smart.isEmpty()) list else {
                val subOrder = HashMap<String, Int>()
                Countries.subs(channels, country).forEachIndexed { i, s -> subOrder[s] = i }
                list.sortedWith(
                    compareBy<CatalogItem>(
                        { idx[it.key]?.sub?.let { s -> subOrder[s] } ?: Int.MAX_VALUE },
                        { smart[it.key] ?: Int.MAX_VALUE },
                    ),
                )
            }
        }
        g.startsWith(SPORT_PREFIX) -> {
            val idx = Countries.index(channels)
            val country = g.removePrefix(SPORT_PREFIX).substringBefore(SUB_SEP)
            val sub = sectionOf(g)
            val sp = g.substringAfterLast(SUB_SEP)
            smartSorted(channels.filter { idx[it.key]?.let { p -> p.country == country && p.sub == sub && p.sport == sp } == true }, smart)
        }
        g.startsWith(SUB_PREFIX) -> {
            val idx = Countries.index(channels)
            val country = g.removePrefix(SUB_PREFIX).substringBefore(SUB_SEP)
            val s = g.substringAfter(SUB_SEP)
            smartSorted(channels.filter { idx[it.key]?.let { p -> p.country == country && p.sub == s } == true }, smart)
        }
        else -> channels.filter { it.genres.firstOrNull() == g }
    }
}

private fun smartSorted(list: List<CatalogItem>, smart: Map<String, Int>): List<CatalogItem> =
    if (smart.isEmpty()) list else list.sortedBy { smart[it.key] ?: Int.MAX_VALUE }

/** Offline channels are left out of every group except Favorites. */
internal fun applyHidden(list: List<CatalogItem>, g: String, hidden: Set<String>): List<CatalogItem> =
    if (hidden.isEmpty() || g == GROUP_FAVORITES) list else list.filter { it.key !in hidden }

/** Provider numbers when the playlist has them, otherwise 1..n in playlist order (like TiviMate). */
internal fun channelNumbers(channels: List<CatalogItem>): Map<String, Int> {
    LiveLists.of(channels)?.let { return it.numbers }
    val numbered = channels.any { it.number != null }
    val m = HashMap<String, Int>(channels.size * 2)
    channels.forEachIndexed { i, c ->
        val n = if (numbered) c.number else i + 1
        if (n != null) m[c.key] = n
    }
    return m
}

internal fun numbersToChannels(channels: List<CatalogItem>, numbers: Map<String, Int>): Map<Int, CatalogItem> {
    LiveLists.of(channels)?.let { if (it.numbers === numbers) return it.byNumber }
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
