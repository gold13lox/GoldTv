package app.reelbox.tv.ui.screens.live

import app.reelbox.tv.data.Catalog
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

    /**
     * Lowercase, accent-free, punctuation → single spaces ("TSN 1 ᴴᴰ" → "tsn 1", "Télé-Québec" → "tele quebec").
     * A plain loop: this runs several times for every channel, and regex replaces were a large part of
     * the time Live TV needed to sort a big playlist on a Fire TV Stick.
     */
    fun norm(s: String): String {
        val low = s.lowercase()
        var ascii = true
        for (ch in low) if (ch.code >= 128) { ascii = false; break }
        // Most names are plain ASCII: skip the (slow) Unicode decomposition for those.
        val plain = if (ascii) low else JNormalizer.normalize(low, JNormalizer.Form.NFD)
        val sb = StringBuilder(plain.length)
        var gap = false
        for (ch in plain) {
            if (ch in 'a'..'z' || ch in '0'..'9' || ch == '+') {
                if (gap && sb.isNotEmpty()) sb.append(' ')
                gap = false
                sb.append(ch)
            } else if (!ascii && Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) {
                // An accent left over from the decomposition: dropped, it doesn't split the word.
            } else {
                gap = true
            }
        }
        return sb.toString()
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
    fun isJunkName(raw: String): Boolean = isJunkName(raw, norm(raw))

    /** [isJunkName] when `norm(raw)` is already known as [n]. */
    private fun isJunkName(raw: String, n: String): Boolean {
        val s = raw.trim()
        if (s.none { it.isLetterOrDigit() }) return true
        if (hasDecoRun(s)) return true
        // "** PLUTO **", "=*= ADULT =*=": 2+ decoration marks on both sides of all-caps text with no number.
        if (decoCount(s) >= 2 && decoCount(s.reversed()) >= 2 && s.none { it.isLowerCase() } && !hasDigit(s)) return true
        // "CANADA", "CA SPORTS", "ENGLISH CHANNELS", "USA ENTERTAINMENT", "CAT": label words only.
        var onlyLabels = true
        var start = 0
        while (start <= n.length) {
            var end = n.indexOf(' ', start)
            if (end < 0) end = n.length
            if (end > start) {
                val w = n.substring(start, end)
                if (w != "+" && w !in labelWords) { onlyLabels = false; break }
            }
            start = end + 1
        }
        // No words at all, or label words only.
        if (onlyLabels) return true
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
        "bloomberg" to "bnn bloomberg|bnn|bloomberg",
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
        "flo" to "flo ?sports|flo ?hockey|flsp|flo",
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

    // ------------------------------------------------------------------ network names for the drop-downs

    const val FLO = "FloSports"

    /** How a network is written in the Live TV drop-downs (News → CBC, CNN…; Sports → TSN, Sportsnet…). */
    private val DISPLAY: Map<String, String> = mapOf(
        "cbc news" to "CBC News", "ctv news" to "CTV News", "global news" to "Global News", "cp24" to "CP24", "cpac" to "CPAC",
        "cnn" to "CNN", "msnbc" to "MSNBC", "fox news" to "Fox News", "cnbc" to "CNBC", "bloomberg" to "Bloomberg",
        "bbc news" to "BBC News", "sky news" to "Sky News", "abc news" to "ABC News", "cbs news" to "CBS News",
        "nbc news" to "NBC News", "newsnation" to "NewsNation", "hln" to "HLN", "fox business" to "Fox Business",
        "weather" to "Weather", "newsmax" to "Newsmax", "al jazeera" to "Al Jazeera", "gb news" to "GB News",
        "euronews" to "Euronews", "france 24" to "France 24", "dw" to "DW",
        "tsn" to "TSN", "flo" to FLO, "sportsnet" to "Sportsnet", "onesoccer" to "OneSoccer", "espn" to "ESPN", "fox sports" to "Fox Sports",
        "nbc sports" to "NBC Sports", "cbs sports" to "CBS Sports", "tnt" to "TNT / TBS", "nfl" to "NFL", "nba" to "NBA",
        "mlb" to "MLB", "nhl" to "NHL", "golf" to "Golf", "big ten" to "Big Ten", "sec" to "SEC", "acc" to "ACC",
        "sky sports" to "Sky Sports", "tnt sports uk" to "BT Sport", "bein" to "beIN Sports", "dazn" to "DAZN",
        "eurosport" to "Eurosport", "premier sports" to "Premier Sports", "tennis" to "Tennis", "fight network" to "Fight Network",
        "ufc" to "UFC", "wwe" to "WWE", "willow" to "Willow", "tva sports" to "TVA Sports", "rds" to "RDS",
        "cbc" to "CBC", "ctv" to "CTV", "global" to "Global", "citytv" to "Citytv", "chch" to "CHCH", "omni" to "OMNI",
        "abc" to "ABC", "cbs" to "CBS", "nbc" to "NBC", "fox" to "Fox", "pbs" to "PBS", "cw" to "The CW", "bbc" to "BBC",
        "itv" to "ITV", "channel 4" to "Channel 4", "channel 5" to "Channel 5",
    )

    /** In News a network's news channel and its local stations share one drop-down ("CBC News Network" + "CBC Vancouver" → CBC). */
    private val NEWS_MERGE: Map<String, String> = mapOf(
        "cbc news" to "CBC", "ctv news" to "CTV", "global news" to "Global", "abc news" to "ABC", "cbs news" to "CBS",
        "nbc news" to "NBC", "bbc news" to "BBC", "fox business" to "Fox News",
    )

    private val labels: List<String> = NETWORKS.map { DISPLAY[it.first] ?: it.first.uppercase() }
    private val newsLabels: List<String> = NETWORKS.mapIndexed { i, it -> NEWS_MERGE[it.first] ?: labels[i] }

    /** Label → position: big networks first, in the order of [NETWORKS]. */
    private val labelOrder: Map<String, Int> = HashMap<String, Int>().also { m ->
        for (i in NETWORKS.indices) for (l in listOf(newsLabels[i], labels[i])) if (l !in m) m[l] = i
    }

    /** The network a channel belongs to ("TSN 4" → "TSN", "CNN International" → "CNN"), or null if not a known one. */
    fun networkLabel(title: String, news: Boolean): String? {
        val m = networkPattern.matcher(norm(title))
        if (!m.lookingAt()) return null
        for (i in 1..m.groupCount()) if (m.start(i) >= 0) return if (news) newsLabels[i - 1] else labels[i - 1]
        return null
    }

    /** Position of a drop-down label among the known networks; unknown labels (Hockey, Other…) come after them. */
    fun labelPosition(label: String): Int = labelOrder[label] ?: Int.MAX_VALUE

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
        rankOf(title, norm(title), rawName?.let { norm(it) }.orEmpty(), categoryLanguage(categories))

    /** [n] = `norm(title)`, [rawNorm] = `norm` of the provider's raw name ("" if none). */
    private fun rankOf(title: String, n: String, rawNorm: String, catLang: Int): Rank {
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
    fun rankAll(channels: List<CatalogItem>): Map<String, Int> = analyse(channels).smart

    /** Result of one pass over a playlist's channels: which entries are junk, and the smart order. */
    class Analysis(val junk: Set<String>, val smart: Map<String, Int>)

    /**
     * Junk detection and smart ranking for every channel in ONE pass: each name is normalised once and
     * shared by both. Runs in the background once per playlist; the result is kept on disk (see [LiveIndexStore]).
     */
    fun analyse(channels: List<CatalogItem>): Analysis {
        val junk = HashSet<String>()
        // Thousands of channels share a handful of provider folders: work out each folder's language once.
        val folderLang = HashMap<List<String>, Int>()
        val ranks = arrayOfNulls<Rank>(channels.size)
        for (i in channels.indices) {
            val c = channels[i]
            val raw = c.variants.firstOrNull()?.rawName
            val n = norm(c.title)
            val rawNorm = when {
                raw == null -> ""
                raw == c.title -> n
                else -> norm(raw)
            }
            val isJunk = runCatching {
                (c.variants.isNotEmpty() && c.variants.all { it.url.isBlank() || !it.url.contains("://") }) ||
                    isJunkName(c.title, n) || (raw != null && raw != c.title && isJunkName(raw, rawNorm))
            }.getOrDefault(false)
            if (isJunk) junk += c.key
            val catLang = folderLang.getOrPut(c.categories) { categoryLanguage(c.categories) }
            ranks[i] = runCatching { rankOf(c.title, n, rawNorm, catLang) }.getOrNull()
        }
        // Sort positions, not pairs; a stable sort keeps the provider's order between equal ranks.
        val order = (0 until channels.size).sortedWith { a, b ->
            val ra = ranks[a]
            val rb = ranks[b]
            when {
                ra == null && rb == null -> 0
                ra == null -> 1
                rb == null -> -1
                else -> rankOrder.compare(ra, rb)
            }
        }
        val smart = HashMap<String, Int>(channels.size * 2)
        order.forEachIndexed { pos, i ->
            val key = channels[i].key
            if (!smart.containsKey(key)) smart[key] = pos
        }
        return Analysis(junk, smart)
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
    /** Ready-made group lists and counts for [channels]; kept here so they live as long as this prep. */
    val lists: LiveLists? = null,
    /** The unfiltered list this was built from. */
    private val base: List<CatalogItem>? = null,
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

        /** Ready-made groups of the last prepared list (see [LiveLists.of]). */
        fun lastLists(): LiveLists? = last?.lists

        /**
         * [base] = the profile's live channels of catalog [source]. Runs in the background.
         *
         * The slow part (which entries are junk, each channel's country / type / sport, the smart network
         * order) comes from the playlist's [LiveIndex]: worked out once per playlist and kept on disk, so
         * this only filters, sorts and builds the group lists.
         */
        fun build(base: List<CatalogItem>, order: String, source: Any?, profile: Any?): LivePrep {
            synchronized(buildLock) {
                // Start-up prepares the list ahead of time; a Live tab opened meanwhile waits here and reuses it.
                cached(source, profile, order)?.takeIf { it.base === base }?.let { return it }
                val index = LiveIndexStore.get((source as? Catalog)?.live?.takeIf { it.isNotEmpty() } ?: base)
                val clean = base.filterNot { it.key in index.junk }.let { if (it.isEmpty()) base else it }
                val list = when (order) {
                    "number" -> clean.sortedWith(compareBy<CatalogItem> { it.number ?: Int.MAX_VALUE })
                    "az" -> {
                        // Lower-case each title once, not on every comparison.
                        val keyed = clean.map { it.title.lowercase() to it }
                        keyed.sortedBy { it.first }.map { it.second }
                    }
                    else -> clean
                }
                val smart = if (order == "number" || order == "az") emptyMap() else index.smart
                val lists = LiveLists.build(list, index.places, smart)
                return LivePrep(source, profile, order, list, smart, lists.hasCountries, lists, base).also { last = it }
            }
        }

        private val buildLock = Any()
    }
}
