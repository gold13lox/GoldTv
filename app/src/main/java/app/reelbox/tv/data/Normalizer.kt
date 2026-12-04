package app.reelbox.tv.data

import java.text.Normalizer as JNormalizer

/**
 * Turns messy provider names like "|EN| The Matrix (1999) [4K HEVC]" into
 * a clean title + year + quality, and builds the key used to merge duplicates.
 */
object Normalizer {

    // Leading tags: "[EN] ", "|DE| ", "(UK) ", "EN - ", "4K: ", "NF | "
    private val prefixRe = Regex("""^\s*(?:\[[^\]]{1,16}]|\|[^|]{1,16}\||\([A-Z]{2,4}\)|[A-Z0-9+]{2,4}\s?(?:-|:|\|)\s)\s*""")
    private val noiseRe = Regex(
        """(?i)[\[(]?\b(4K|UHD|2160p?|FHD|1080[pi]?|FULL ?HD|HD|720p?|SD|480p?|576p?|HEVC|H\.?26[45]|x26[45]|HDR10\+?|HDR|DV|DOLBY ?VISION|60 ?FPS|50 ?FPS|MULTI[- ]?SUBS?|MULTI|VOSTFR|DUAL ?AUDIO|ENG? SUBS?|RAW|BACKUP)\b[\])]?"""
    )
    private val parenYearRe = Regex("""[(\[]\s*((?:19|20)\d{2})\s*[)\]]""")
    private val dashYearRe = Regex("""\s[-–]\s*((?:19|20)\d{2})\s*$""")
    private val seRe = Regex("""(?i)\bS(\d{1,2})\s?[-.]?\s?E(\d{1,4})\b""")
    private val bareYearRe = Regex("""\s((?:19|20)\d{2})$""")
    private val maxYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 1
    private val emptyBracketsRe = Regex("""[(\[]\s*[)\]]""")
    private val spacesRe = Regex("""\s{2,}""")

    data class Parsed(val title: String, val year: Int?, val season: Int?, val episode: Int?)

    fun parse(raw: String): Parsed {
        var s = raw.replace('_', ' ').trim()
        repeat(3) { s = prefixRe.replaceFirst(s, "") }

        var season: Int? = null
        var episode: Int? = null
        seRe.find(s)?.let {
            season = it.groupValues[1].toInt()
            episode = it.groupValues[2].toInt()
            s = s.substring(0, it.range.first)
        }

        var year: Int? = null
        parenYearRe.find(s)?.let { year = it.groupValues[1].toInt(); s = s.removeRange(it.range) }
        if (year == null) dashYearRe.find(s)?.let { year = it.groupValues[1].toInt(); s = s.removeRange(it.range) }

        s = noiseRe.replace(s, " ")
        s = emptyBracketsRe.replace(s, " ")
        s = spacesRe.replace(s, " ").trim().trimEnd('-', '|', ':', '–', ' ').trim()
        // "The Matrix 1999": a bare trailing year, but not a title like "Blade Runner 2049" or "1917".
        if (year == null) bareYearRe.find(s)?.let {
            val y = it.groupValues[1].toInt()
            val rest = s.substring(0, it.range.first).trim()
            if (y in 1920..maxYear && rest.split(' ').size >= 2) { year = y; s = rest }
        }
        if (s.isEmpty()) s = raw.trim()
        return Parsed(s, year, season, episode)
    }

    fun quality(title: String, category: String = ""): Quality {
        val q = qualityOf(title)
        return if (q != Quality.UNKNOWN) q else qualityOf(category)
    }

    // Compiled once: these run for every playlist entry.
    private val uhdRe = Regex("""\b(4K|UHD|2160P?)\b""")
    private val fhdRe = Regex("""\b(FHD|1080[PI]?|FULL ?HD)\b""")
    private val hdRe = Regex("""\b(HD|720P?)\b""")
    private val sdRe = Regex("""\b(SD|480P?|576P?)\b""")
    private val marksRe = Regex("\\p{Mn}+")
    private val nonAlnumRe = Regex("[^a-z0-9]+")

    private fun qualityOf(text: String): Quality {
        val t = text.uppercase()
        return when {
            uhdRe.containsMatchIn(t) -> Quality.UHD
            fhdRe.containsMatchIn(t) -> Quality.FHD
            hdRe.containsMatchIn(t) -> Quality.HD
            sdRe.containsMatchIn(t) -> Quality.SD
            else -> Quality.UNKNOWN
        }
    }

    /** Lowercase, accent-free, punctuation-free. Used for keys and search. */
    fun simplify(s: String): String =
        JNormalizer.normalize(s.lowercase(), JNormalizer.Form.NFD)
            .replace(marksRe, "")
            .replace("&", " and ")
            .replace(nonAlnumRe, " ")
            .trim()

    fun key(kind: Kind, title: String, year: Int?): String {
        val t = simplify(title).removePrefix("the ").replace(" ", "")
        return when (kind) {
            Kind.LIVE -> "live:$t"
            Kind.MOVIE -> "movie:$t:${year ?: ""}"
            Kind.SERIES -> "series:$t:${year ?: ""}"
        }
    }

    private val adultRe = Regex("""(?i)\b(xxx|adults?|18\+|for adults|porn|erotic)\b""")
    fun isAdult(vararg texts: String?): Boolean = texts.any { it != null && adultRe.containsMatchIn(it) }
}
