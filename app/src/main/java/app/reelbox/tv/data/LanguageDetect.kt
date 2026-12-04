package app.reelbox.tv.data

import java.text.Normalizer as JNormalizer

/**
 * Is a title English-language? Pure functions (no Android), so they can be unit-tested.
 *
 * Signals, strongest first:
 *  - the title itself written in Arabic, Cyrillic, Devanagari, CJK… script → not English;
 *  - TMDB `original_language` (and `spoken_languages`);
 *  - the provider's tags: category names like "EN | ACTION", "|AR| AFLAM", "TURKISH SERIES",
 *    "NETFLIX AR", "4K-AR", and stream-name prefixes like "EN - ", "[AR] ", "TR: ";
 *  - nothing at all → treated as English.
 */
object LanguageDetect {

    enum class Signal { ENGLISH, FOREIGN, NONE }

    // Short codes: only count when they look like a tag (start/end of a category, or next to | [ ] ( ) - : /),
    // and are written in capitals, so "Movies in 4K" or "Sci-Fi" never trigger them.
    private val EN_CODES = setOf("EN", "ENG", "UK", "US", "USA", "CA", "CAN", "AU", "AUS", "NZ", "IE", "GB", "IRL")
    private val FOREIGN_CODES = setOf(
        "AR", "ARA", "ARB", "TR", "TUR", "TRK", "IN", "IND", "FR", "FRA", "FRE", "VF", "VFF", "VFQ", "QC",
        "DE", "GER", "DEU", "ES", "ESP", "SPA", "LAT", "LATAM", "MX", "IT", "ITA", "PT", "POR", "BR", "PTBR",
        "NL", "NLD", "PL", "POL", "PLK", "RU", "RUS", "UA", "UKR", "KU", "KUR", "KRD", "FA", "IR", "IRN",
        "PK", "PAK", "UR", "URD", "TA", "TAM", "TE", "TEL", "ML", "MAL", "KN", "BN", "BD", "PB", "PUN",
        "KR", "KO", "KOR", "JP", "JA", "JAP", "JPN", "CN", "CHN", "ZH", "CHI", "HK", "TW", "TH", "THA",
        "VN", "VIE", "PH", "FIL", "PHL", "INDO", "GR", "GRE", "ELL", "RO", "ROM", "ROU", "HU", "HUN",
        "CZ", "CZE", "SK", "SVK", "HR", "HRV", "SR", "SRB", "RS", "BG", "BUL", "ALB", "MK", "BIH",
        "SWE", "NOR", "DK", "DAN", "FIN", "ISL", "HEB", "ISR", "AZE", "AFG", "SOM", "ETH",
        "EG", "EGY", "SA", "KSA", "AE", "UAE", "KW", "QA", "LB", "LBN", "SY", "SYR", "IQ", "IRQ", "JO",
        "PAL", "OM", "YE", "LY", "SD", "MAR", "DZ", "ALG", "TN", "TUN", "EXYU", "YU",
    )

    // Whole words: count anywhere in a category name (accents removed, any case).
    private val EN_WORDS = setOf("ENGLISH", "AMERICAN", "BRITISH", "HOLLYWOOD", "CANADIAN", "CANADA", "AUSTRALIAN", "IRISH")
    private val FOREIGN_WORDS = setOf(
        "ARABIC", "ARAB", "ARABE", "ARABIA", "AFLAM", "MOSALSALAT", "MUSALSALAT", "MOSALSAL", "KHALIJI", "KHALEEJI",
        "EGYPTIAN", "MASRI", "SYRIAN", "LEBANESE", "MAGHREB", "MAGHREBI", "MAROC", "DZAIR",
        "TURKISH", "TURK", "TURKCE", "TURKIYE", "DIZI", "DIZILER", "DIZILERI", "YERLI", "FILMLER", "FILMLERI", "TURCAS",
        "HINDI", "BOLLYWOOD", "TOLLYWOOD", "KOLLYWOOD", "MOLLYWOOD", "LOLLYWOOD", "INDIAN", "DESI", "TAMIL", "TELUGU",
        "MALAYALAM", "KANNADA", "PUNJABI", "BANGLA", "BENGALI", "MARATHI", "GUJARATI", "URDU", "PAKISTANI",
        "PERSIAN", "FARSI", "IRANIAN", "KURDISH", "KURDI", "AFGHAN", "PASHTO", "DARI",
        "FRENCH", "FRANCAIS", "FRANCAISE", "FRANCE", "QUEBEC", "QUEBECOIS", "VOSTFR", "VOST", "VOSE",
        "GERMAN", "DEUTSCH", "DEUTSCHE", "SPANISH", "ESPANOL", "ESPANA", "CASTELLANO", "LATINO", "LATINOS", "LATINA",
        "MEXICAN", "MEXICO", "NOVELAS", "TELENOVELAS", "TELENOVELA", "ITALIAN", "ITALIANO", "ITALIA",
        "PORTUGUESE", "PORTUGUES", "PORTUGAL", "BRASIL", "BRAZIL", "BRASILEIRO", "DUBLADO", "LEGENDADO", "DOBLADO",
        "SUBTITULADO", "DUTCH", "NEDERLANDS", "VLAAMS", "POLISH", "POLSKI", "POLSKA", "LEKTOR", "RUSSIAN", "RUSSIA",
        "UKRAINIAN", "ROMANIAN", "ROMANA", "GREEK", "ALBANIAN", "SHQIP", "BALKAN", "SERBIAN", "CROATIAN", "BOSNIAN",
        "BULGARIAN", "HUNGARIAN", "MAGYAR", "CZECH", "SLOVAK", "SWEDISH", "SVENSKA", "NORWEGIAN", "NORSK", "DANISH",
        "DANSK", "FINNISH", "SUOMI", "NORDIC", "SCANDINAVIAN", "HEBREW", "ISRAELI", "KOREAN", "KOREA", "KDRAMA",
        "JAPANESE", "JAPAN", "CHINESE", "CHINA", "MANDARIN", "CANTONESE", "CDRAMA", "TAIWANESE", "THAI",
        "VIETNAMESE", "FILIPINO", "PINOY", "TAGALOG", "INDONESIAN", "MALAY", "ASIAN", "ASIA",
        "SOMALI", "AMHARIC", "HABESHA", "ETHIOPIAN", "SWAHILI",
    )
    /** "EN SUB", "SUBBED": English subtitles on a film in another language. */
    private val SUB_WORDS = setOf("SUB", "SUBS", "SUBBED", "SUBTITLED", "SUBTITLES")
    private val TAG_DELIMS = "|[]()-:/"
    private val AMBIGUOUS_CODES = setOf("IN", "IT", "US", "CAN")
    private val TAG_CHARS = charArrayOf('[', '|', '(', ':', '-')

    private val marksRe = Regex("\\p{Mn}+")

    /** Language signal of one provider category name ("EN | ACTION", "ARABIC MOVIES", "NETFLIX AR"…). */
    fun category(name: String): Signal = scan(name, wholeIsTag = false)

    private class Tok(val text: String, val upperInSource: Boolean, val tagPos: Boolean)

    private fun tokens(src: String, wholeIsTag: Boolean): List<Tok> {
        val out = ArrayList<Tok>(8)
        var i = 0
        val n = src.length
        while (i < n) {
            if (!src[i].isLetterOrDigit()) { i++; continue }
            val start = i
            while (i < n && src[i].isLetterOrDigit()) i++
            val raw = src.substring(start, i)
            var p = start - 1
            while (p >= 0 && src[p] == ' ') p--
            var q = i
            while (q < n && src[q] == ' ') q++
            val nextToDelim = (p >= 0 && src[p] in TAG_DELIMS) || (q < n && src[q] in TAG_DELIMS)
            val plain = JNormalizer.normalize(raw, JNormalizer.Form.NFD).replace(marksRe, "").uppercase()
            // "IN" / "IT" are also English words ("IN THEATERS"): as a first word they need a real delimiter.
            val tagPos = wholeIsTag || nextToDelim || q >= n || (p < 0 && plain !in AMBIGUOUS_CODES)
            val upper = raw.none { it.isLowerCase() }
            out += Tok(plain, upper, tagPos)
        }
        return out
    }

    private fun scan(src: String, wholeIsTag: Boolean): Signal {
        if (src.isBlank()) return Signal.NONE
        val toks = tokens(src, wholeIsTag)
        var enWord = false
        var foreignWord = false
        var enCode = false
        var foreignCode = false
        for ((idx, t) in toks.withIndex()) {
            val w = t.text
            if (w in SUB_WORDS) {
                val prev = toks.getOrNull(idx - 1)?.text
                if (prev == "MULTI") continue
                // "EN SUB" / "ENGLISH SUBBED" / bare "SUBBED": subtitled, so not English audio.
                return Signal.FOREIGN
            }
            when {
                w in EN_WORDS -> enWord = true
                w in FOREIGN_WORDS -> foreignWord = true
                t.upperInSource && t.tagPos && w in EN_CODES -> enCode = true
                t.upperInSource && t.tagPos && w in FOREIGN_CODES -> foreignCode = true
            }
        }
        return when {
            // Words beat codes: "AR | ENGLISH MOVIES" is English, "EN | TURKISH SERIES" is not.
            enWord -> Signal.ENGLISH
            foreignWord -> Signal.FOREIGN
            enCode -> Signal.ENGLISH
            foreignCode -> Signal.FOREIGN
            foreignScript(src) -> Signal.FOREIGN
            else -> Signal.NONE
        }
    }

    // Leading tags of a stream name: "[AR] ", "|EN| ", "(TR) ", "EN - ", "AR: ", "4K-AR - ", "EN| ".
    private val prefixRe = Regex("""^\s*(?:\[([^\]]{1,20})]|\|([^|]{1,20})\||\(([^)]{1,12})\)|([A-Za-z0-9+\-]{2,8})\s?[-:|])\s*""")
    // Tags elsewhere in the name: "Title [AR]", "Title |FR|", "Title (TR)".
    private val innerTagRe = Regex("""\[([^\]]{1,20})]|\|([^|]{1,20})\||\(([A-Z]{2,4}(?:[-/ ][A-Z]{2,4})?)\)""")
    // Release words that never appear in real titles.
    private val releaseRe = Regex("""(?i)\b(VOSTFR|VOST|VOSE|SUBBED|LEGENDADO|DUBLADO|SUBTITULADO|ENG?[ .-]?SUBS?)\b""")

    /** Language signal from one stream name: only its tags, never the words of the title itself. */
    fun rawName(name: String): Signal {
        if (name.isBlank()) return Signal.NONE
        // Most names have no tags at all: skip the regexes (this runs for every title once per playlist).
        if (name.indexOfAny(TAG_CHARS) < 0) return if (releaseRe.containsMatchIn(name)) Signal.FOREIGN else Signal.NONE
        val tags = ArrayList<String>(3)
        var s = name
        repeat(3) {
            val m = prefixRe.find(s) ?: return@repeat
            m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.let { tags += it }
            s = s.substring(m.range.last + 1)
        }
        innerTagRe.findAll(s).forEach { m -> m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.let { tags += it } }
        releaseRe.find(name)?.let { return Signal.FOREIGN }
        var en = false
        var foreign = false
        for (t in tags) when (scan(t, wholeIsTag = true)) {
            Signal.ENGLISH -> en = true
            Signal.FOREIGN -> foreign = true
            Signal.NONE -> {}
        }
        return when {
            en -> Signal.ENGLISH
            foreign -> Signal.FOREIGN
            else -> Signal.NONE
        }
    }

    /**
     * True when the text contains letters from a non-Latin script (Arabic, Hebrew, Cyrillic, Greek,
     * Indic, Thai, CJK, Hangul) or a flag emoji of a non-English-speaking country.
     */
    fun foreignScript(text: String): Boolean {
        var i = 0
        val n = text.length
        while (i < n) {
            val cp = Character.codePointAt(text, i)
            val len = Character.charCount(cp)
            when {
                cp < 0x0370 -> {}
                cp in 0x0370..0x03FF || cp in 0x0400..0x052F || cp in 0x0590..0x05FF ||
                    cp in 0x0600..0x06FF || cp in 0x0750..0x077F || cp in 0x0900..0x0DFF ||
                    cp in 0x0E00..0x0E7F || cp in 0x1100..0x11FF || cp in 0x3040..0x30FF ||
                    cp in 0x3400..0x4DBF || cp in 0x4E00..0x9FFF || cp in 0xAC00..0xD7AF ||
                    cp in 0xFB50..0xFDFF || cp in 0xFE70..0xFEFF -> return true
                cp in 0x1F1E6..0x1F1FF -> {
                    // Flag emoji: two regional-indicator letters.
                    val j = i + len
                    if (j < n) {
                        val cp2 = Character.codePointAt(text, j)
                        if (cp2 in 0x1F1E6..0x1F1FF) {
                            val code = "${'A' + (cp - 0x1F1E6)}${'A' + (cp2 - 0x1F1E6)}"
                            if (code !in ENGLISH_FLAGS) return true
                            i = j + Character.charCount(cp2)
                            continue
                        }
                    }
                }
            }
            i += len
        }
        return false
    }

    private val ENGLISH_FLAGS = setOf("US", "CA", "GB", "AU", "NZ", "IE", "UM")

    private fun hasEnglishFlag(text: String): Boolean {
        var i = 0
        val n = text.length
        while (i < n) {
            val cp = Character.codePointAt(text, i)
            val len = Character.charCount(cp)
            if (cp in 0x1F1E6..0x1F1FF && i + len < n) {
                val cp2 = Character.codePointAt(text, i + len)
                if (cp2 in 0x1F1E6..0x1F1FF) {
                    val code = "${'A' + (cp - 0x1F1E6)}${'A' + (cp2 - 0x1F1E6)}"
                    if (code in ENGLISH_FLAGS) return true
                }
            }
            i += len
        }
        return false
    }

    /**
     * Provider-side signal for a title: any English tag wins over foreign ones (the same movie is
     * often listed under "EN" and "AR" and merged into one item), and a non-Latin title is always foreign.
     */
    fun provider(
        title: String,
        categories: List<String>,
        rawNames: List<String>,
        categorySignal: (String) -> Signal = ::category,
    ): Signal {
        if (foreignScript(title)) return Signal.FOREIGN
        var en = false
        var foreign = false
        for (c in categories) when (if (hasEnglishFlag(c)) Signal.ENGLISH else categorySignal(c)) {
            Signal.ENGLISH -> en = true
            Signal.FOREIGN -> foreign = true
            Signal.NONE -> {}
        }
        if (!en) for (r in rawNames) {
            when (if (hasEnglishFlag(r)) Signal.ENGLISH else rawName(r)) {
                Signal.ENGLISH -> { en = true; break }
                Signal.FOREIGN -> foreign = true
                Signal.NONE -> {}
            }
        }
        if (!en && !foreign && rawNames.any { foreignScript(it) }) foreign = true
        return when {
            en -> Signal.ENGLISH
            foreign -> Signal.FOREIGN
            else -> Signal.NONE
        }
    }

    /**
     * Final answer. TMDB's original language is trusted first: "en" → English; another language →
     * foreign, unless the provider explicitly tags it English and TMDB lists English among its spoken
     * languages (co-productions, or a mismatched TMDB hit). Without TMDB the provider's tags decide,
     * and a title nothing says anything about counts as English.
     */
    fun isEnglish(title: String, originalLanguage: String?, spokenLanguages: List<String>, provider: Signal): Boolean {
        if (foreignScript(title)) return false
        val ol = originalLanguage?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "xx" }
        val spokenEn = spokenLanguages.any { it.equals("en", ignoreCase = true) }
        return when {
            ol == "en" -> true
            ol != null -> provider == Signal.ENGLISH && spokenEn
            provider == Signal.ENGLISH -> true
            provider == Signal.FOREIGN -> false
            else -> spokenLanguages.isEmpty() || spokenEn
        }
    }
}
