package app.reelbox.tv.data

/**
 * A–Z sort key for titles. Pure functions (no Android), so they can be unit-tested.
 *
 * Providers put tags and symbols in front of names ("AR| Title", "[AR] Title", "4K-AR - Title",
 * "★ Title"), which makes tagged titles float to the top of an alphabetical list. The key ignores
 * those, ignores a leading "The / A / An", and puts titles written in another script (Arabic,
 * Cyrillic, CJK…) after everything written in Latin letters.
 */
object TitleSort {
    /** Quality / service tags that are never the first word of a real title when followed by - : | */
    private val PLAIN_TAGS = setOf(
        "4K", "UHD", "FHD", "HD", "SD", "HEVC", "H265", "H264", "HDR", "3D", "VOD", "MULTI", "NF", "AMZ", "DSNP", "NEW",
    )
    private const val LAST = '￿'

    fun key(title: String): String {
        var s = title.trim()
        // Up to three tags in a row: "[AR] |4K| EN - Title".
        var guard = 0
        while (guard++ < 3) {
            val rest = stripTag(s) ?: break
            s = rest
        }
        // Symbols and punctuation in front of the first letter or digit.
        var i = 0
        while (i < s.length && !s[i].isLetterOrDigit()) i++
        s = s.substring(i).lowercase()
        if (s.isEmpty()) return LAST.toString()
        s = when {
            s.startsWith("the ") -> s.substring(4)
            s.startsWith("an ") -> s.substring(3)
            s.startsWith("a ") && s.length > 2 -> s.substring(2)
            else -> s
        }.trimStart()
        if (s.isEmpty()) return LAST.toString()
        // Another alphabet: after every Latin title, still in order among themselves.
        return if (s[0].code >= 0x0370) LAST + s else s
    }

    /** [s] without its leading tag, or null when it doesn't start with one. */
    private fun stripTag(s: String): String? {
        if (s.isEmpty()) return null
        when (s[0]) {
            '[' -> {
                val end = s.indexOf(']')
                if (end in 1..24 && end < s.length - 1) return s.substring(end + 1).trimStart()
            }
            '|' -> {
                val end = s.indexOf('|', 1)
                if (end in 1..24 && end < s.length - 1) return s.substring(end + 1).trimStart()
                // "| Title": a lone separator is handled by the symbol skip.
            }
            '(' -> {
                val end = s.indexOf(')')
                if (end in 2..8 && end < s.length - 1 && isTagCode(s.substring(1, end))) return s.substring(end + 1).trimStart()
            }
        }
        // "AR| Title", "EN - Title", "TR: Title", "4K-AR - Title": a short upper-case code, then a separator.
        var i = 0
        while (i < s.length && i < 9) {
            val c = s[i]
            val inCode = c.isUpperCase() || c.isDigit() || c == '+' ||
                (c == '-' && i + 1 < s.length && (s[i + 1].isUpperCase() || s[i + 1].isDigit()))
            if (!inCode) break
            i++
        }
        if (i < 2 || i > 8) return null
        var j = i
        if (j < s.length && s[j] == ' ') j++
        if (j + 1 >= s.length) return null
        val sep = s[j]
        if (sep != '|' && sep != ':' && sep != '-') return null
        if (!isTagCode(s.substring(0, i), strict = sep != '|')) return null
        return s.substring(j + 1).trimStart()
    }

    /** "AR", "EN", "4K-AR", "UHD": only codes a provider would use as a tag (never "X-MEN", "WALL-E"; "IT" only before a |). */
    private fun isTagCode(code: String, strict: Boolean = true): Boolean {
        if (code.isEmpty() || code.none { it.isLetter() } || code.any { it.isLowerCase() }) return false
        val parts = code.split('-', '+', ' ').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return false
        var known = false
        for (p in parts) {
            when {
                p in PLAIN_TAGS -> known = true
                strict && (p == "IT" || p == "IN" || p == "US" || p == "CAN") -> return false // also plain English words
                LanguageDetect.category(p) != LanguageDetect.Signal.NONE -> known = true
                else -> return false
            }
        }
        return known
    }
}
