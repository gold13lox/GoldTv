package app.reelbox.tv.ui.screens.live

import app.reelbox.tv.data.CatalogItem
import java.util.regex.Pattern
import java.text.Normalizer as JNormalizer

/**
 * Live TV clean-up and "smart" channel order:
 *  - [isJunk]: separator / placeholder entries ("##### CA SPORTS #####", "---- ENGLISH ----", "★ VIP ★",
 *    a bare "CANADA" or "SPORTS" label, entries without a stream) are left out of Live TV.
 *  - [rankAll]: inside a country's sections channels are grouped by network, big well-known networks
 *    first (TSN 1–5, then Sportsnet ONE/East/Ontario/West/Pacific/360…; CBC News Network, CTV News, CNN…),
 *    natural number order inside a network, radio/event/odd feeds after the main channels, and
 *    French (then Spanish and other languages) at the bottom.
 * Pure Kotlin, run in the background once per channel list.
 */
internal object ChannelOrder {

    // ------------------------------------------------------------------ text helpers

    private val marksRe = Regex("\\p{Mn}+")
    private val nonWordRe = Regex("[^a-z0-9+]+")

    /** Lowercase, accent-free, punctuation → single spaces ("TSN 1 ᴴᴰ" → "tsn 1", "Télé-Québec" → "tele quebec"). */
    fun norm(s: String): String {
        val low = s.lowercase()
        // Most names are plain ASCII: skip the (slow) Unicode decomposition for those.
        val plain = if (low.all { it.code < 128 }) low else JNormalizer.normalize(low, JNormalizer.Form.NFD).replace(marksRe, "")
        return plain.replace(nonWordRe, " ").trim()
    }


    // ------------------------------------------------------------------ junk / separators

    private const val DECO = "#=*★☆~_▬━─═•●◆◇■□▪▫►◄▶◀»«✦✪✯⭐♦♠♣♥✓✔-"
    private val decoSet: Set<Char> = DECO.toSet()

    /** Three or more decoration characters in a row: "#####", "----", "★★★", "=-=". */
    private fun hasDecoRun(s: String): Boolean {
        var run = 0
        for (c in s) {
            run = if (c in decoSet) run + 1 else 0
            if (run >= 3) return true
        }
        return false
    }

    /** Words that make up category / country / language labels, never a channel on their own. */
    private val labelWords: Set<String> = (
        "us usa america american ca can cdn canada canadian uk gb gbr england british britain united kingdom states " +
            "ie irl ireland irish au aus australia nz zealand new fr france de ger germany es spain it italy pt portugal " +
            "nl netherlands be ch at se no dk fi pl tr gr ro hu cz in pk ph mx br lat latam arabic ar exyu af africa " +
            "carib caribbean jp kr cn asia asian europe european world international intl " +
            "en eng english french francais quebec qc spanish espanol latino hindi punjabi " +
            "sports sport news entertainment kids music documentaries docs lifestyle religious religion " +
            "shopping general local locals regional premium vip channels ppv events event live info information " +
            "cat category categories group groups section separator adult adults xxx backup test " +
            "hd fhd uhd sd 4k hevc and of the all only"
        ).split(' ').filter { it.isNotEmpty() }.toSet()

    private fun hasDigit(s: String) = s.any { it in '0'..'9' }

    /** Separator or placeholder line rather than a real channel. Conservative: real names never match. */
    fun isJunkName(raw: String): Boolean {
        val s = raw.trim()
        if (s.none { it.isLetterOrDigit() }) return true
        if (hasDecoRun(s)) return true
        // "** PLUTO **", "=*= ADULT =*=": 2+ decoration marks on both sides of all-caps text with no number.
        if (decoCount(s) >= 2 && decoCount(s.reversed()) >= 2 && s.none { it.isLowerCase() } && !hasDigit(s)) return true
        val n = norm(s)
        val words = n.split(' ').filter { it.isNotEmpty() && it != "+" }
        if (words.isEmpty()) return true
        // "CANADA", "CA SPORTS", "ENGLISH CHANNELS", "USA ENTERTAINMENT", "CAT": label words only.
        if (words.all { it in labelWords }) return true
        // "ROGERS SUPER…" package labels (no number: real feeds carry one).
        if (n.startsWith("rogers super") && !hasDigit(n)) return true
        return false
    }

    /** Decoration marks at the start of [s] (spaces between them don't count). */
    private fun decoCount(s: String): Int {
        var n = 0
        for (c in s) {
            if (c.isWhitespace()) continue
            if (c in decoSet) n++ else break
        }
        return n
    }

    /** Checks the clean title, the provider's raw name and whether there is any stream at all. */
    fun isJunk(title: String, rawName: String?, urls: List<String>): Boolean {
        if (urls.isNotEmpty() && urls.all { it.isBlank() || !it.contains("://") }) return true
        return isJunkName(title) || (rawName != null && isJunkName(rawName))
    }

    fun isJunk(c: CatalogItem): Boolean =
        isJunk(c.title, c.variants.firstOrNull()?.rawName, c.variants.map { it.url })

    // ------------------------------------------------------------------ language

    const val LANG_EN = 0
    const val LANG_FR = 1
    const val LANG_OTHER = 2

    private val frenchNamePattern: Pattern = Pattern.compile(
        "(?:rds\\d*|tva|noovo|radio canada|ici|tele quebec|telequebec|tv5|unis|canal d|canal vie|vrak|series\\+|historia|" +
            "evasion|prise 2|casa|moi et cie|lcn|rdi|super ecran|cinepop|yoopa|meteomedia|addik ?tv|addiktv|artv|savoir|tfo|" +
            "zeste|z tele|ztele|elle fictions|musique ?plus|musiqueplus|explora|frissons|planete\\+|qub|tele mag|telemag|" +
            "v tele|canal savoir|teleqc|tele 5)(?![a-z])",
    )
    // Word lists (whole words of the normalised name), checked with set lookups: regexes with look-behinds
    // over every name were too slow for a Fire TV Stick on big playlists.
    private fun words(s: String): Set<String> = s.split(' ').filter { it.isNotEmpty() }.toSet()
    private val frenchTags = words("fr qc french francais quebec vf")
    private val spanishWords = words(
        "univision unimas telemundo galavision deportes espanol tudn estrella azteca latino universo telefe tlnovelas " +
            "tr3s spanish hispanic hispano mexico mexicana mexicano es sp esp",
    )
    private val otherLangWords = words(
        "punjabi hindi tamil telugu malayalam gujarati bangla bengali urdu arabic portuguese portugues italian italiano " +
            "german deutsch polish polska filipino tagalog chinese cantonese mandarin korean vietnamese russian ukrainian " +
            "greek persian farsi turkish somali tigrinya amharic",
    )
    private const val FRENCH_ACCENTS = "éèêëàâçôûùîïœÉÈÊÀÇÔ"
    private const val SPANISH_ACCENTS = "ñáíóú¡¿ÑÁÍÓÚ"

    private fun tokens(n: String): List<String> = if (n.isEmpty()) emptyList() else n.split(' ')

    /** 0 = English, 1 = French, 2 = Spanish / other languages. */
    fun language(title: String, rawName: String?, categories: List<String>): Int =
        languageOf(title, norm(title), rawName?.let { norm(it) }.orEmpty(), categoryLanguage(categories))

    /** Language a provider folder points at ("CA| FRENCH", "LATINO | SPORTS"); [LANG_EN] when it says nothing. */
    fun categoryLanguage(categories: List<String>): Int {
        val w = categories.flatMap { tokens(norm(it)) }
        return when {
            w.any { it in frenchTags } -> LANG_FR
            w.any { it in spanishWords || it in otherLangWords } -> LANG_OTHER
            else -> LANG_EN
        }
    }

    private fun languageOf(title: String, n: String, raw: String, catLang: Int): Int {
        if (frenchNamePattern.matcher(n).lookingAt()) return LANG_FR
        val w = tokens(n)
        if (w.any { it in spanishWords || it in otherLangWords }) return LANG_OTHER
        if (catLang == LANG_FR || w.any { it in frenchTags } || tokens(raw).any { it in frenchTags }) return LANG_FR
        if (title.any { it in SPANISH_ACCENTS }) return LANG_OTHER
        if (title.any { it in FRENCH_ACCENTS }) return LANG_FR
        // Country tags in the raw name ("ES: …") or the folder.
        if (catLang == LANG_OTHER || raw.substringBefore(' ') in spanishWords) return LANG_OTHER
        return LANG_EN
    }

    // ------------------------------------------------------------------ networks

    /** Known networks, most important first. Each pattern is matched at the start of the normalised name. */
    private val NETWORKS: List<Pair<String, String>> = listOf(
        // News (Canada first, then US, UK, international)
        "cbc news" to "cbc news|cbc newsworld",
        "ctv news" to "ctv news",
        "global news" to "global news",
        "cp24" to "cp ?24",
        "cpac" to "cpac",
        "cnn" to "cnn",
        "msnbc" to "msnbc|ms now",
        "fox news" to "fox news",
        "cnbc" to "cnbc",
        "bloomberg" to "bloomberg",
        "bbc news" to "bbc (?:world )?news",
        "sky news" to "sky news",
        "abc news" to "abc news",
        "cbs news" to "cbs news",
        "nbc news" to "nbc news",
        "newsnation" to "news ?nation",
        "hln" to "hln|headline news",
        "fox business" to "fox business",
        "weather" to "(?:the )?weather (?:network|channel)|twn|fox weather|accuweather",
        "newsmax" to "newsmax",
        "al jazeera" to "al ?jazeera",
        "gb news" to "gb news",
        "euronews" to "euronews",
        "france 24" to "france ?24",
        "dw" to "dw",
        // Sports: Canada, then the big US networks and leagues, then the rest
        "tsn" to "tsn",
        "sportsnet" to "sportsnet|sn(?= ?(?:1|one|360|east|west|ontario|pacific|world|now|\\+)(?![a-z]))",
        "onesoccer" to "one ?soccer",
        "espn" to "espnews|espnu|espn",
        "fox sports" to "fs1|fs2|fox sports|fox soccer",
        "nbc sports" to "nbc ?sports|nbcsn",
        "cbs sports" to "cbs sports",
        "tnt" to "tnt sports|tnt|tbs|trutv",
        "nfl" to "nfl",
        "nba" to "nba",
        "mlb" to "mlb",
        "nhl" to "nhl",
        "golf" to "golf",
        "big ten" to "big ten|btn",
        "sec" to "sec network|sec",
        "acc" to "acc network|acc",
        "sky sports" to "sky sports",
        "tnt sports uk" to "bt sport",
        "bein" to "bein",
        "dazn" to "dazn",
        "eurosport" to "eurosport",
        "premier sports" to "premier sports",
        "tennis" to "tennis",
        "fight network" to "fight network",
        "ufc" to "ufc",
        "wwe" to "wwe",
        "willow" to "willow",
        "tva sports" to "tva sports",
        "rds" to "rds\\d*",
        // Broadcast networks and locals
        "cbc" to "cbc",
        "ctv" to "ctv\\d*",
        "global" to "global",
        "citytv" to "citytv|city",
        "chch" to "chch",
        "omni" to "omni",
        "abc" to "abc",
        "cbs" to "cbs",
        "nbc" to "nbc",
        "fox" to "fox",
        "pbs" to "pbs",
        "cw" to "the cw|cw",
        "bbc" to "bbc",
        "itv" to "itv\\d*",
        "channel 4" to "channel 4",
        "channel 5" to "channel 5",
    )

    // One regex for all networks (one capturing group each, in priority order): a single pass per name.
    // The patterns only use non-capturing groups, so group i + 1 is network i.
    private val networkPattern: Pattern =
        Pattern.compile("(?:the )?(?:" + NETWORKS.joinToString("|") { "(" + it.second + ")" } + ")(?![a-z])")
    private val UNKNOWN = NETWORKS.size

    /** Sportsnet's own order: ONE, East, Ontario, West, Pacific, 360, World. */
    private val sportsnetOrder = listOf("1", "one", "east", "ontario", "west", "pacific", "360", "world")

    /** Networks whose channels have a well-known order of their own (compact names, main channel first). */
    private val subOrders: Map<String, List<String>> = mapOf(
        "espn" to listOf("espn", "espn2", "espnu", "espnews"),
        "fox sports" to listOf("fs1", "foxsports1", "fs2", "foxsports2"),
        "cnn" to listOf("cnn", "cnninternational", "cnnheadlinenews"),
    )

    /** Radio, event-only and other odd feeds: listed after a section's main channels. */
    private val oddWords = words("audio event events ppv backup alt alternate test overflow multiplex espn+ replay dvr rogers")
    private val oddPhrases = listOf(
        "pay per view", "centre ice", "center ice", "sunday ticket", "league pass", "extra innings", "season pass", "no event",
    )
    private val gameNumberRe = Regex("^(?:game|match)\\d+$")

    private fun isOdd(n: String): Boolean {
        val w = tokens(n)
        for (i in w.indices) {
            val t = w[i]
            if (t in oddWords) return true
            // "TSN Radio" but not "ICI Radio-Canada" (a TV network).
            if (t == "radio" && w.getOrNull(i + 1) != "canada") return true
            // "NHL Game 3", "Match 12": event-only feeds.
            if ((t == "game" || t == "match") && w.getOrNull(i + 1)?.let { s -> s.isNotEmpty() && s.all { it in '0'..'9' } } == true) return true
            if ((t.startsWith("game") || t.startsWith("match")) && gameNumberRe.matches(t)) return true
        }
        return oddPhrases.any { n.contains(it) }
    }

    /** "tsn 1" → "tsn000001": plain string compare gives natural number order. */
    private fun natural(s: String): String {
        val out = StringBuilder(s.length + 8)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == ' ') { i++; continue }
            if (c !in '0'..'9') { out.append(c); i++; continue }
            var j = i
            while (j < s.length && s[j] in '0'..'9') j++
            var start = i
            while (start < j - 1 && s[start] == '0') start++ // drop leading zeros ("01" = "1")
            repeat((6 - (j - start)).coerceAtLeast(0)) { out.append('0') }
            out.append(s, start, j)
            i = j
        }
        return out.toString()
    }

    data class Rank(val lang: Int, val odd: Boolean, val prio: Int, val net: String, val sub: Int, val nat: String)

    fun rank(title: String, rawName: String?, categories: List<String>): Rank =
        rankOf(title, rawName?.let { norm(it) }.orEmpty(), categoryLanguage(categories))

    private fun rankOf(title: String, rawNorm: String, catLang: Int): Rank {
        val n = norm(title)
        val lang = languageOf(title, n, rawNorm, catLang)
        val odd = isOdd(n)
        var prio = UNKNOWN
        val bare = n.removePrefix("the ")
        var net = bare.substringBefore(' ')
        var rest = bare.substringAfter(' ', "")
        // lookingAt: matched at the start of the name only (no scan over every position).
        val m = networkPattern.matcher(n)
        if (m.lookingAt()) {
            for (i in 1..m.groupCount()) {
                if (m.start(i) >= 0) { prio = i - 1; break }
            }
            if (prio != UNKNOWN) {
                net = NETWORKS[prio].first
                rest = n.substring(m.end()).trim()
            }
        }
        val fixed = subOrders[net]
        val sub = when {
            fixed != null -> fixed.indexOf(n.replace(" ", "")).let { if (it < 0) fixed.size else it }
            net == "sportsnet" -> {
                val w = rest.substringBefore(' ')
                val i = sportsnetOrder.indexOf(w)
                when {
                    rest.isEmpty() -> 0
                    i < 0 -> sportsnetOrder.size
                    i <= 1 -> 1
                    else -> i
                }
            }
            rest.isEmpty() -> 0 // the network's main channel ("TSN", "CNN") before its numbered/regional ones
            else -> 1
        }
        return Rank(lang, odd, prio, net, sub, natural(n))
    }

    private val rankOrder: Comparator<Rank> = Comparator { a, b ->
        when {
            a.lang != b.lang -> a.lang.compareTo(b.lang)
            a.odd != b.odd -> a.odd.compareTo(b.odd)
            a.prio != b.prio -> a.prio.compareTo(b.prio)
            a.net != b.net -> a.net.compareTo(b.net)
            a.sub != b.sub -> a.sub.compareTo(b.sub)
            else -> a.nat.compareTo(b.nat)
        }
    }

    /** Smart position of every channel (key → index). Equal ranks keep the provider's order. */
    fun rankAll(channels: List<CatalogItem>): Map<String, Int> {
        // Thousands of channels share a handful of provider folders: work out each folder's language once.
        val folderLang = HashMap<List<String>, Int>()
        val ranks = channels.map { c ->
            val catLang = folderLang.getOrPut(c.categories) { categoryLanguage(c.categories) }
            c to rankOf(c.title, c.variants.firstOrNull()?.rawName?.let { norm(it) }.orEmpty(), catLang)
        }
        val sorted = ranks.sortedWith { a, b -> rankOrder.compare(a.second, b.second) }
        val out = HashMap<String, Int>(channels.size * 2)
        sorted.forEachIndexed { i, (c, _) -> if (!out.containsKey(c.key)) out[c.key] = i }
        return out
    }
}

/**
 * Live TV channel list prepared in the background for one playlist + order setting: junk removed,
 * sorted (Number / A–Z) or in provider order with the smart network ranks, and whether countries exist.
 */
internal class LivePrep(
    /** The catalog and profile [channels] came from (identity / equality keys). */
    private val source: Any?,
    private val profile: Any?,
    val order: String,
    val channels: List<CatalogItem>,
    /** key → smart position; empty unless the order is "provider". */
    val smart: Map<String, Int>,
    val hasCountries: Boolean,
) {
    fun matches(source: Any?, profile: Any?, order: String): Boolean =
        this.source === source && this.profile == profile && this.order == order

    companion object {
        /**
         * Last result, kept for the whole app: coming back to Live TV (from full screen, another tab) shows
         * the prepared list at once instead of redoing the work (a second or so on a Fire TV Stick).
         */
        @Volatile private var last: LivePrep? = null

        fun cached(source: Any?, profile: Any?, order: String): LivePrep? = last?.takeIf { it.matches(source, profile, order) }

        /** [base] = the profile's live channels of catalog [source]. Runs in the background. */
        fun build(base: List<CatalogItem>, order: String, source: Any?, profile: Any?): LivePrep {
            val clean = base.filterNot { runCatching { ChannelOrder.isJunk(it) }.getOrDefault(false) }
                .let { if (it.isEmpty()) base else it }
            val list = when (order) {
                "number" -> clean.sortedWith(compareBy<CatalogItem> { it.number ?: Int.MAX_VALUE })
                "az" -> clean.sortedBy { it.title.lowercase() }
                else -> clean
            }
            val smart = if (order == "number" || order == "az") emptyMap()
            else runCatching { ChannelOrder.rankAll(list) }.getOrDefault(emptyMap())
            return LivePrep(source, profile, order, list, smart, runCatching { hasCountries(list) }.getOrDefault(false))
                .also { last = it }
        }
    }
}
