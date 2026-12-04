package app.reelbox.tv.data

/**
 * Streaming services ("Netflix", "Prime Video", "Crave"…) a title belongs to, so the Movies
 * and Series tabs can show a row per service. Comes from two places:
 *  - TMDB's watch-provider data (Canada first, then US) and TV networks, when a TMDB key is set;
 *  - the provider's own category names ("NETFLIX MOVIES", "AMAZON PRIME", "HBO MAX"…).
 */
object Services {
    /** Display order of the rows. */
    val ORDER = listOf("Netflix", "Prime Video", "Crave", "Disney+", "Apple TV+", "Paramount+", "Hulu", "Peacock")

    private val patterns: List<Pair<Regex, String>> = listOf(
        Regex("""\bnetflix\b""") to "Netflix",
        Regex("""\b(amazon|prime video|prime)\b""") to "Prime Video",
        Regex("""\bcrave\b""") to "Crave",
        Regex("""\bdisney\s*(\+|plus)?""") to "Disney+",
        Regex("""\bapple\s*tv\s*(\+|plus)\b|\bapple tv\b""") to "Apple TV+",
        // In Canada HBO and Max shows stream on Crave.
        Regex("""\bhbo\b|^max$|\bmax originals?\b|\bstarz\b""") to "Crave",
        Regex("""\bparamount\s*(\+|plus)\b|\bparamount\b""") to "Paramount+",
        Regex("""\bhulu\b""") to "Hulu",
        Regex("""\bpeacock\b""") to "Peacock",
    )

    /** Normalise a TMDB provider/network name or a provider category to one of [ORDER]. */
    fun normalize(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val t = raw.lowercase()
        // "Netflix basic with Ads", "Amazon Prime Video with Ads", "Crave Starz" … all map to the main service.
        return patterns.firstOrNull { it.first.containsMatchIn(t) }?.second
    }

    fun fromCategory(category: String): String? = normalize(category)
}
