package app.reelbox.tv.ui.screens.live

import app.reelbox.tv.data.CatalogItem

/**
 * Works out which country a live channel belongs to, TiviMate-style, from the provider's
 * category names ("US| NEWS", "CA: SPORTS", "|UK| ENTERTAINMENT", "CANADA", "IRELAND - IRISH")
 * or, failing that, from the channel name prefix ("US: CNN", "CA | CBC").
 */
internal object Countries {
    data class Place(val country: String, val sub: String)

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

    private fun placeOf(c: CatalogItem): Place? {
        for (cat in c.categories) parse(cat, full = true)?.let { return it }
        return parse(c.title, full = false)?.let { Place(it.country, "") }
    }

    // One index per channel list (the list object changes when the playlist reloads).
    private var lastList: List<CatalogItem>? = null
    private var lastIndex: Map<String, Place> = emptyMap()
    private var lastOrder: List<String> = emptyList()

    @Synchronized
    fun index(channels: List<CatalogItem>): Map<String, Place> {
        if (channels === lastList) return lastIndex
        // Every channel gets a country (or "Other") and a clear type (News, Sports, Reality…).
        val m = HashMap<String, Place>(channels.size * 2)
        val order = LinkedHashSet<String>()
        for (c in channels) {
            val raw = placeOf(c)
            val type = ChannelTypes.classify(raw?.sub.orEmpty(), c.title, c.genres.firstOrNull())
            m[c.key] = Place(raw?.country ?: OTHER, type)
            if (raw != null) order += raw.country
        }
        lastList = channels
        lastIndex = m
        lastOrder = PINNED.filter { it in order } + order.filter { it !in PINNED }
        return m
    }

    /** Countries in display order: Canada and the US first, then the provider's order. */
    @Synchronized
    fun countries(channels: List<CatalogItem>): List<String> {
        val idx = index(channels)
        val hasOther = idx.values.any { it.country == OTHER }
        return lastOrder + if (hasOther && lastOrder.isNotEmpty()) listOf(OTHER) else emptyList()
    }

    /** Channel types inside one country (News, Sports, Reality…), in a fixed, familiar order. */
    fun subs(channels: List<CatalogItem>, country: String): List<String> {
        val idx = index(channels)
        val present = HashSet<String>()
        for (c in channels) {
            val p = idx[c.key] ?: continue
            if (p.country == country) present += p.sub
        }
        return ChannelTypes.ORDER.filter { it in present }
    }
}
