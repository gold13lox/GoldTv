package app.reelbox.tv.ui.screens.live

import app.reelbox.tv.data.CatalogItem

/**
 * Works out which country a live channel belongs to, TiviMate-style, from the provider's
 * category names ("US| NEWS", "CA: SPORTS", "|UK| ENTERTAINMENT", "CANADA", "IRELAND - IRISH")
 * or, failing that, from the channel name prefix ("US: CNN", "CA | CBC").
 */
internal object Countries {
    /**
     * [sport] is the third level inside News and Sports: the network (TSN, Sportsnet, CNN, CBC…), for sports
     * channels of no known network the sport (Hockey, Soccer…), else "Other news" / "Other sports".
     * Null in every other section, and in a News/Sports section that would have just one such group.
     */
    data class Place(val country: String, val sub: String, val sport: String? = null)

    const val OTHER_NEWS = "Other news"
    const val OTHER_SPORTS = "Other sports"
    /** Sections that open into networks. */
    internal fun hasThird(sub: String) = sub == "Sports" || sub == "News"

    /** Shown first in the list; everything else keeps the provider's order. */
    private val PINNED = listOf("Canada", "United States")
    const val OTHER = "Other"

    private val codes: Map<String, String> = mapOf(
        "US" to "United States", "USA" to "United States",
        "CA" to "Canada", "CAN" to "Canada", "CDN" to "Canada",
        "UK" to "United Kingdom", "GB" to "United Kingdom", "GBR" to "United Kingdom",
        "IE" to "Ireland", "IRL" to "Ireland",
        "AU" to "Australia", "AUS" to "Australia", "NZ" to "New Zealand",
        "FR" to "France", "DE" to "Germany", "GER" to "Germany", "ES" to "Spain", "IT" to "Italy",
        "PT" to "Portugal", "NL" to "Netherlands", "BE" to "Belgium", "CH" to "Switzerland",
        "AT" to "Austria", "SE" to "Sweden", "NO" to "Norway", "DK" to "Denmark", "FI" to "Finland",
        "PL" to "Poland", "TR" to "Turkey", "GR" to "Greece", "RO" to "Romania", "HU" to "Hungary",
        "CZ" to "Czechia", "IN" to "India", "PK" to "Pakistan", "PH" to "Philippines",
        "MX" to "Mexico", "BR" to "Brazil", "LAT" to "Latin America", "LATAM" to "Latin America",
        "AR" to "Arabic", "ARB" to "Arabic", "EXYU" to "Ex-Yu", "AF" to "Africa", "CARIB" to "Caribbean",
        "JP" to "Japan", "KR" to "Korea", "CN" to "China",
    )

    private val names: List<Pair<String, String>> = listOf(
        "united states" to "United States", "america" to "United States", "usa" to "United States",
        "canada" to "Canada", "canadian" to "Canada",
        "united kingdom" to "United Kingdom", "england" to "United Kingdom", "britain" to "United Kingdom",
        "ireland" to "Ireland", "irish" to "Ireland",
        "australia" to "Australia", "new zealand" to "New Zealand", "france" to "France",
        "germany" to "Germany", "spain" to "Spain", "italy" to "Italy", "portugal" to "Portugal",
        "netherlands" to "Netherlands", "india" to "India", "mexico" to "Mexico", "brazil" to "Brazil",
        "latino" to "Latin America", "arabic" to "Arabic", "caribbean" to "Caribbean",
    )

    private val flags: Map<String, String> = mapOf(
        "United States" to "🇺🇸", "Canada" to "🇨🇦", "United Kingdom" to "🇬🇧", "Ireland" to "🇮🇪",
        "Australia" to "🇦🇺", "New Zealand" to "🇳🇿", "France" to "🇫🇷", "Germany" to "🇩🇪", "Spain" to "🇪🇸",
        "Italy" to "🇮🇹", "Portugal" to "🇵🇹", "Netherlands" to "🇳🇱", "Belgium" to "🇧🇪", "Switzerland" to "🇨🇭",
        "Austria" to "🇦🇹", "Sweden" to "🇸🇪", "Norway" to "🇳🇴", "Denmark" to "🇩🇰", "Finland" to "🇫🇮",
        "Poland" to "🇵🇱", "Turkey" to "🇹🇷", "Greece" to "🇬🇷", "Romania" to "🇷🇴", "Hungary" to "🇭🇺",
        "Czechia" to "🇨🇿", "India" to "🇮🇳", "Pakistan" to "🇵🇰", "Philippines" to "🇵🇭", "Mexico" to "🇲🇽",
        "Brazil" to "🇧🇷", "Japan" to "🇯🇵", "Korea" to "🇰🇷", "China" to "🇨🇳",
    )

    fun flag(country: String): String = flags[country] ?: "🌐"

    // "US| NEWS", "|CA| SPORTS", "[UK] Kids", "CA: CBC", "IE - RTE", "US ▎ Locals"
    private val prefixRe = Regex("""^\s*[|\[(]?\s*([A-Za-z]{2,5})\s*[|\]):\-–—▎│/•*]+\s*(.*)$""")
    private val trimRe = Regex("""^[\s|:\-–—▎│/•*]+|[\s|:\-–—▎│/•*]+$""")

    private fun clean(s: String) = s.replace(trimRe, "")

    /** [full] = also accept country names and "UK SPORTS" style (categories only, never channel names). */
    private fun parse(s: String, full: Boolean): Place? {
        if (s.isBlank()) return null
        prefixRe.matchEntire(s)?.let { m ->
            codes[m.groupValues[1].uppercase()]?.let { return Place(it, clean(m.groupValues[2])) }
        }
        if (!full) return null
        val t = s.trim()
        val low = t.lowercase()
        for ((n, c) in names) {
            if (low.startsWith(n) && (low.length == n.length || !low[n.length].isLetter())) {
                return Place(c, clean(t.substring(n.length)))
            }
        }
        // "UK SPORTS": an upper-case country code as the first word.
        val first = t.substringBefore(' ')
        if (first.length in 2..4 && first == first.uppercase() && t.length > first.length) {
            codes[first]?.let { return Place(it, clean(t.substring(first.length))) }
        }
        return null
    }

    // One index per channel list (the list object changes when the playlist reloads).
    private var lastList: List<CatalogItem>? = null
    private var lastIndex: Map<String, Place> = emptyMap()
    private var lastOrder: List<String> = emptyList()
    private var lastHasOther = false

    /**
     * key → place for [channels]. Lists prepared for Live TV never get here (see [LiveLists]); this is
     * the fallback for any other list, and reuses the playlist's [LiveIndex] when it covers the channels.
     */
    @Synchronized
    fun index(channels: List<CatalogItem>): Map<String, Place> {
        if (channels === lastList) return lastIndex
        val global = LiveIndexStore.latest()?.places.orEmpty()
        val m: Map<String, Place> = if (global.isNotEmpty() && channels.all { it.key in global }) global else places(channels)
        val order = LinkedHashSet<String>()
        var other = false
        for (c in channels) {
            val p = m[c.key] ?: continue
            if (p.country == OTHER) other = true else order += p.country
        }
        lastList = channels
        lastIndex = m
        lastOrder = orderCountries(order)
        lastHasOther = other
        return m
    }

    /** Canada and the US first, then the provider's order. */
    internal fun orderCountries(found: Collection<String>): List<String> = PINNED.filter { it in found } + found.filter { it !in PINNED }

    /**
     * Every channel gets a country (or "Other") and a clear type (News, Sports, Reality…).
     * Slow on big playlists (regular expressions per channel): run in the background, once per playlist
     * (see [LiveIndexStore]). Folder names repeat thousands of times, so each is analysed only once.
     */
    internal fun places(channels: List<CatalogItem>): Map<String, Place> {
        val m = HashMap<String, Place>(channels.size * 4 / 3 + 16)
        val folderPlace = HashMap<String, Place?>()
        val folderInfo = HashMap<String, ChannelTypes.CategoryInfo>()
        val shared = HashMap<Place, Place>()
        for (c in channels) {
            var raw: Place? = null
            for (cat in c.categories) {
                val p = if (folderPlace.containsKey(cat)) folderPlace[cat] else parse(cat, full = true).also { folderPlace[cat] = it }
                if (p != null) { raw = p; break }
            }
            if (raw == null) raw = parse(c.title, full = false)?.let { Place(it.country, "") }
            val sub = raw?.sub.orEmpty()
            val info = folderInfo.getOrPut(sub) { ChannelTypes.categoryInfo(sub) }
            val n = ChannelTypes.norm(c.title)
            // FloSports event channels sit in pay-per-view folders: they belong under Sports → FloSports.
            val net = ChannelOrder.networkLabel(c.title, news = false)
            val type = if (net == ChannelOrder.FLO) "Sports" else ChannelTypes.classify(info, n, c.genres.firstOrNull())
            val country = raw?.country ?: OTHER
            val sport = when (type) {
                "Sports" -> net
                    ?: ChannelTypes.sportNorm(info.norm, n, country).let { if (it == ChannelTypes.GENERAL_SPORTS) OTHER_SPORTS else "\u0001$it" }
                "News" -> ChannelOrder.networkLabel(c.title, news = true) ?: OTHER_NEWS
                else -> null
            }
            val place = Place(country, type, sport)
            m[c.key] = shared.getOrPut(place) { place }
        }
        // Tidy the third level: a sport with a single channel joins "Other sports", and a News / Sports
        // section that ends up with one group only gets no third level at all.
        val counts = HashMap<Place, Int>()
        for (p in m.values) if (p.sport != null) counts[p] = (counts[p] ?: 0) + 1
        val fixed = HashMap<Place, Place>()
        for ((p, n) in counts) {
            val label = p.sport ?: continue
            val out = when {
                !label.startsWith("\u0001") -> p
                n >= 2 -> p.copy(sport = label.substring(1))
                else -> p.copy(sport = OTHER_SPORTS)
            }
            fixed[p] = shared.getOrPut(out) { out }
        }
        val perSection = HashMap<String, HashSet<String>>()
        for (p in fixed.values) perSection.getOrPut(p.country + "\u0000" + p.sub) { HashSet() } += p.sport ?: continue
        for ((from, to) in fixed.entries.toList()) {
            if ((perSection[to.country + "\u0000" + to.sub]?.size ?: 0) < 2) {
                val bare = Place(to.country, to.sub, null)
                fixed[from] = shared.getOrPut(bare) { bare }
            }
        }
        if (fixed.isNotEmpty()) for (e in m.entries) fixed[e.value]?.let { e.setValue(it) }
        return m
    }

    /** Sort the whole playlist once in the background (called when a playlist finishes loading). */
    fun warm(all: List<CatalogItem>) {
        if (all.isNotEmpty()) LiveIndexStore.get(all)
    }

    /** Countries in display order: Canada and the US first, then the provider's order. */
    @Synchronized
    fun countries(channels: List<CatalogItem>): List<String> {
        index(channels)
        return lastOrder + if (lastHasOther && lastOrder.isNotEmpty()) listOf(OTHER) else emptyList()
    }

    /** The networks (and sports) inside one country's News or Sports section, big networks first. */
    fun sports(channels: List<CatalogItem>, country: String, sub: String = "Sports"): List<String> {
        val idx = index(channels)
        val present = HashSet<String>()
        for (c in channels) {
            val p = idx[c.key] ?: continue
            if (p.country == country && p.sub == sub && p.sport != null) present += p.sport
        }
        return orderSports(present)
    }

    /** Shown first inside a country, in this order (the owner watches news and sports most). */
    private val FIRST_SUBS = listOf("News", "Sports")

    /** [present] types in display order: News, Sports, then the rest A–Z with "Other" last. */
    internal fun orderSubs(present: Collection<String>): List<String> =
        FIRST_SUBS.filter { it in present } +
            present.filter { it != "Other" && it !in FIRST_SUBS }.sortedBy { it.lowercase() } +
            if ("Other" in present) listOf("Other") else emptyList()

    /** Third-level groups in display order: known networks (big ones first), then sports A–Z, "Other …" last. */
    internal fun orderSports(present: Collection<String>): List<String> {
        fun isOther(s: String) = s == OTHER_NEWS || s == OTHER_SPORTS || s == ChannelTypes.GENERAL_SPORTS
        return present.filter { !isOther(it) }
            .sortedWith(compareBy<String>({ ChannelOrder.labelPosition(it) }, { it.lowercase() })) + present.filter { isOther(it) }
    }

    /** Channel types inside one country: News, Sports, then the rest A–Z with "Other" last. */
    fun subs(channels: List<CatalogItem>, country: String): List<String> {
        val idx = index(channels)
        val present = HashSet<String>()
        for (c in channels) {
            val p = idx[c.key] ?: continue
            if (p.country == country) present += p.sub
        }
        return orderSubs(present)
    }
}
