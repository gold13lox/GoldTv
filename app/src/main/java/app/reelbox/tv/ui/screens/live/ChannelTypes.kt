package app.reelbox.tv.ui.screens.live

/**
 * Sorts a live channel into a clear type (News, Sports, Reality, Drama…) so each country in
 * Live TV can be broken down the way people actually look for channels. Uses the provider's
 * category ("US| NEWS", "CA: ENTERTAINMENT") and the channel's own name ("TSN 1", "HGTV", "CBC News").
 */
internal object ChannelTypes {
    /** Display order inside a country. */
    val ORDER = listOf(
        "Networks & Locals", "News", "Sports", "Entertainment", "Reality", "Drama", "Comedy",
        "Movies", "Kids", "Documentary", "Lifestyle", "Music", "Events & PPV", "24/7",
        "Religion", "Shopping", "Radio", "Other",
    )

    private fun re(words: String) = Regex("""(?<![a-z0-9])(?:$words)(?![a-z0-9])""")

    // Checked in this order; the first match wins. Category text is checked before channel names.
    private val categoryRules: List<Pair<Regex, String>> = listOf(
        re("24/7|24-7|247") to "24/7",
        re("ppv|pay per view|events?|live events?") to "Events & PPV",
        re("radio") to "Radio",
        re("news|nachrichten|info") to "News",
        re("sports?|nhl|nba|nfl|mlb|mls|ufc|wwe|epl|premier league|football|soccer|hockey|golf|tennis|racing|f1|boxing|cricket|rugby|dazn|espn\\+?") to "Sports",
        re("kids?|children|family|cartoons?|junior|enfants") to "Kids",
        re("movies?|films?|cinema|premium|vod") to "Movies",
        re("documentar(y|ies)|docs?|science|nature|history|discovery") to "Documentary",
        re("reality") to "Reality",
        re("drama|series|soap") to "Drama",
        re("comedy|sitcoms?") to "Comedy",
        re("music|musique|concerts?") to "Music",
        re("lifestyle|food|cooking|home|travel|fashion|outdoors?|hunting|fishing") to "Lifestyle",
        re("religio(n|us)|faith|christian|church|islam|gospel") to "Religion",
        re("shopping|shop") to "Shopping",
        re("locals?|local channels|affiliates?|networks?|east|west|pacific|regional") to "Networks & Locals",
        re("entertainment|general|variety|channels?|tv|uk|usa|canada") to "Entertainment",
    )

    private val nameRules: List<Pair<Regex, String>> = listOf(
        re("24/7|24-7") to "24/7",
        re("ppv|event") to "Events & PPV",
        re("news|cnn|msnbc|cnbc|fox news|newsmax|bloomberg|cbc news|ctv news|global news|cp24|cpac|bbc news|sky news|gb news|al jazeera|euronews|france 24|dw|cbs news|abc news|nbc news|weather|twc|newsworld|lci|bfm") to "News",
        re("espn\\d?|espn2|espnu|tsn\\d?|sportsnet\\w*|sn\\d?|sn1|nhl|nba|nfl|mlb|mls|ufc|wwe|dazn|bein\\w*|fs1|fs2|fox sports|cbs sports|nbc sports|golf|tennis|sky sports|bt sport|tnt sports|eurosport|racing|fight|willow|acc|sec network|big ten|btn|tsn|rds\\d?|tva sports") to "Sports",
        re("disney\\w*|nick\\w*|nickelodeon|cartoon|boomerang|pbs kids|treehouse|ytv|family|teletoon|baby|kids|cbeebies|cbbc|universal kids|discovery family") to "Kids",
        re("hbo\\w*|showtime|starz\\w*|cinemax|crave\\d?|tcm|amc|movie\\w*|cinema|film\\w*|hallmark\\w*|lifetime movies|lmn|epix|mgm\\+?|ifc|sundance|super channel|paramount network") to "Movies",
        re("discovery\\w*|nat ?geo\\w*|national geographic|history\\w*|science|smithsonian|animal planet|investigation discovery|id|cottage life|documentary|curiosity|love nature") to "Documentary",
        re("tlc|bravo|e!|e! entertainment|lifetime|a&e|oxygen|mtv\\d?|vh1|we tv|slice|own|reality") to "Reality",
        re("fx|fxx|fxm|usa network|tnt|tbs drama|syfy|showcase|w network|bbc drama|alibi|drama|series|universal tv") to "Drama",
        re("comedy central|comedy|tbs|adult swim|gold|dave|ctv comedy") to "Comedy",
        re("music|mtv live|cmt|much|bet|stingray|vevo|revolt|mezzo|kerrang|kiss") to "Music",
        re("food network|cooking|hgtv|travel|diy|magnolia|home|tastemade|fashion|outdoor|sportsman|wild tv|w xyz") to "Lifestyle",
        re("ewtn|tbn|daystar|god|gospel|faith|church|3abn") to "Religion",
        re("qvc|hsn|shop\\w*|jewelry") to "Shopping",
        // Broadcast networks and their local stations: "ABC 7 New York", "CBC Vancouver", "CTV Toronto", "Global BC", "Citytv".
        re("abc|cbs|nbc|fox|pbs|cw|the cw|mynetwork|ion|telemundo|univision|cbc|ctv|ctv2|global|citytv|city|cityt|omni|chch|cpac|tvo|knowledge|tele-quebec|tva|noovo|radio-canada|ici|bbc|itv|channel 4|channel 5|rte|virgin media|tg4") to "Networks & Locals",
    )

    const val GENERAL_SPORTS = "General sports"

    private val sportRules: List<Pair<Regex, String>> = listOf(
        re("nhl|hockey|khl|ahl|ohl|whl|chl|canucks|oilers|leafs|habs|flames|jets") to "Hockey",
        re("nba|wnba|basketball|raptors|ncaab|march madness") to "Basketball",
        re("mlb|baseball|blue jays") to "Baseball",
        re("nfl|cfl|ncaaf|college football|american football|redzone|red zone") to "Football",
        re("soccer|mls|premier league|epl|la ?liga|serie a|bundesliga|ligue 1|uefa|champions league|europa|fifa|world cup|concacaf|dazn football|tsn soccer|beinsport|bein sports?|sky sports football|football") to "Soccer",
        re("ufc|boxing|wwe|aew|mma|wrestling|fight\\w*|pfl|bellator|dazn boxing") to "Fighting",
        re("f1|formula 1|nascar|indycar|motogp|racing|motorsport|speed") to "Racing",
        re("golf|pga|lpga") to "Golf",
        re("tennis|atp|wta|wimbledon") to "Tennis",
        re("cricket|ipl|willow") to "Cricket",
        re("rugby") to "Rugby",
        re("curling|ski|olympic|olympics") to "Winter & Olympics",
    )

    // Compiled once (they used to be compiled again for every sports channel).
    private val footballWordRe = Regex("(?<![a-z])football(?![a-z])")
    private val soccerHintRe = Regex("soccer|premier|epl|liga|serie|bundesliga|uefa|champions|mls|fifa")

    /** Which sport a Sports channel is mainly about; "football" means soccer outside the US and Canada. */
    fun sport(category: String, name: String, country: String): String = sportNorm(norm(category), norm(name), country)

    /** [sport] for texts that already went through [norm]. */
    fun sportNorm(c: String, n: String, country: String): String {
        val northAmerica = country == "United States" || country == "Canada"
        for (pass in 0..1) {
            val text = if (pass == 0) n else c
            if (text.isEmpty()) continue
            for ((r, s) in sportRules) {
                if (!r.containsMatchIn(text)) continue
                if (s == "Soccer" && northAmerica && footballWordRe.containsMatchIn(text) && !soccerHintRe.containsMatchIn(text)) {
                    return "Football"
                }
                return s
            }
        }
        return GENERAL_SPORTS
    }

    private val punct = Regex("""[|:\[\]()]+""")
    private val spaces = Regex("""\s+""")
    fun norm(s: String) = s.lowercase()
        .replace('_', ' ')
        .replace(punct, " ")
        .replace(spaces, " ")
        .trim()

    // The rule lists split where classify() switches between them (no per-channel list copies).
    private val categoryFirst = categoryRules.take(2)
    private val categoryMiddle = categoryRules.takeWhile { it.second != "Entertainment" }
    private val categoryGeneric = categoryRules.last().first
    private val nameFirst = nameRules.take(4)
    private val nameRest = nameRules.drop(4)

    /**
     * What a provider folder says by itself. Thousands of channels share a few hundred folders, so
     * this is worked out once per folder name (see [Countries]) instead of once per channel.
     */
    class CategoryInfo(
        /** The folder name after [norm]. */
        val norm: String,
        /** "24/7" or "Events & PPV": folders about how it's shown win outright. */
        val first: String?,
        /** The folder's own type (News, Sports…), null for generic names. */
        val middle: String?,
        /** A generic folder name ("ENTERTAINMENT", "GENERAL", "CHANNELS"). */
        val generic: Boolean,
    )

    fun categoryInfo(category: String): CategoryInfo {
        val c = norm(category)
        if (c.isEmpty()) return CategoryInfo(c, null, null, false)
        return CategoryInfo(
            c,
            categoryFirst.firstOrNull { it.first.containsMatchIn(c) }?.second,
            categoryMiddle.firstOrNull { it.first.containsMatchIn(c) }?.second,
            categoryGeneric.containsMatchIn(c),
        )
    }

    /**
     * @param category provider category with the country prefix already removed (may be blank)
     * @param name channel name
     * @param genre the app's own live genre guess (News/Sports/Movies/…), used as a last resort
     */
    fun classify(category: String, name: String, genre: String?): String = classify(categoryInfo(category), norm(name), genre)

    /** [classify] with the folder already analysed and the channel name already through [norm]. */
    fun classify(cat: CategoryInfo, n: String, genre: String?): String {
        // Folders that are about *how* it's shown win outright: "PPV", "24/7".
        cat.first?.let { return it }
        // A channel's own name is the strongest signal for news/sports/kids ("CBC News" in an "ENTERTAINMENT" folder).
        for ((r, t) in nameFirst) if (r.containsMatchIn(n)) return t
        // Then the folder, unless its name is generic: those let the channel name decide first.
        cat.middle?.let { return it }
        for ((r, t) in nameRest) if (r.containsMatchIn(n)) return t
        if (cat.generic) return "Entertainment"
        return when (genre) {
            "News", "Sports", "Movies", "Kids", "Music", "Documentary", "Entertainment", "Religion", "Shopping", "Radio" -> genre
            else -> if (cat.norm.isNotEmpty()) "Entertainment" else "Other"
        }
    }
}
