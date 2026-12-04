package app.reelbox.tv.data

/**
 * Collapses hundreds of provider categories and multi-language genre strings into
 * a small fixed set: Action, Comedy, Anime, ...
 *
 * Sources of evidence, strongest first: TMDB genres (if enriched), provider genre
 * field, provider category name, the title itself.
 */
object GenreClassifier {

    val MOVIE_GENRES = listOf(
        "Action", "Adventure", "Animation", "Anime", "Comedy", "Crime", "Documentary", "Drama",
        "Family", "Fantasy", "History", "Horror", "Kids", "Music", "Mystery", "Romance",
        "Sci-Fi", "Stand-up", "Thriller", "War", "Western", "Reality", "Christmas",
    )
    val LIVE_GROUPS = listOf("News", "Sports", "Movies", "Kids", "Music", "Documentary", "Entertainment", "Religion", "Shopping", "Radio", "Other")

    /** keyword (lowercase, accent-free) → canonical genre. Covers EN/DE/FR/ES/IT/NL/PT/TR/PL. */
    private val synonyms: List<Pair<Regex, String>> = listOf(
        "action|aktion|accion|azione|aksiyon|akcja|martial arts|kampfsport" to "Action",
        "adventure|abenteuer|aventure|aventura|avventura|macera|przygod" to "Adventure",
        "animation|animated|animiert|animacion|animazione|animacao|animasyon|zeichentrick|cartoon|dessin anime" to "Animation",
        "anime|crunchyroll|manga|shonen|isekai" to "Anime",
        "comedy|komodie|comedie|comedia|commedia|komedi|komedia|sitcom" to "Comedy",
        "crime|krimi|policier|crimen|poliziesco|kryminal|gangster" to "Crime",
        "documentar|dokumentar|dokumentation|doku|docu|belgesel|dokument" to "Documentary",
        "drama|dram" to "Drama",
        "family|familie|famille|familia|famiglia|aile|rodzin" to "Family",
        "fantasy|fantastique|fantasia|fantastik|fantastyk" to "Fantasy",
        "history|historie|histoire|historia|storico|tarih|historisch|historical" to "History",
        "horror|horreur|terror|orrore|korku" to "Horror",
        "kids|kinder|enfant|ninos|infantil|bambini|cocuk|dzieci|children|junior" to "Kids",
        "music|musik|musique|musica|muzik|muzyka|concert|konzert|musical" to "Music",
        "mystery|mystere|misterio|mistero|gizem|tajemnic|mystik" to "Mystery",
        "romance|romantik|romantic|romantique|romantico|romantyczn|liebe" to "Romance",
        "sci fi|scifi|science fiction|sciencefiction|science-fiction|ciencia ficcion|fantascienza|bilim kurgu" to "Sci-Fi",
        "stand up|standup|stand-up" to "Stand-up",
        "thriller|suspense|gerilim" to "Thriller",
        "war\\b|krieg|guerre|guerra|savas|wojen|military" to "War",
        "western|wildwest" to "Western",
        "reality|realityshow|tv real" to "Reality",
        "christmas|weihnacht|noel|navidad|natale|xmas" to "Christmas",
    ).map { (k, v) -> Regex("""\b(?:$k)""") to v }

    private val liveSynonyms: List<Pair<Regex, String>> = listOf(
        "news|nachrichten|info|actualit|noticias|haber|cnn|bbc news|sky news|fox news|al jazeera" to "News",
        "sport|football|futbol|soccer|nba|nfl|nhl|mlb|ufc|dazn|espn|tsn|golf|tennis|f1|formula|racing|cricket|rugby|bein|eurosport|ppv" to "Sports",
        "movie|cinema|kino|film|hbo|cinemax|showtime|starz|tcm|amc|sky cinema" to "Movies",
        "kids|kinder|cartoon|disney|nick|junior|baby|boomerang|cbeebies|teen" to "Kids",
        "music|musik|mtv|vh1|hits|radio" to "Music",
        "docu|discovery|national geographic|nat geo|history|animal planet|science|doku" to "Documentary",
        "relig|church|christian|islam|quran|god tv" to "Religion",
        "shop|qvc|hsn" to "Shopping",
    ).map { (k, v) -> Regex("""\b(?:$k)""") to v }

    fun classify(kind: Kind, providerGenres: List<String>, category: String, title: String): List<String> {
        if (kind == Kind.LIVE) return listOf(liveGroup(category, title))
        val out = LinkedHashSet<String>()
        val genreText = Normalizer.simplify(providerGenres.joinToString(" "))
        synonyms.forEach { (re, g) -> if (re.containsMatchIn(genreText)) out += g }
        val catText = Normalizer.simplify(category)
        synonyms.forEach { (re, g) -> if (re.containsMatchIn(catText)) out += g }
        // Titles are weak evidence; only trust very specific words.
        val t = Normalizer.simplify(title)
        if (christmasRe.containsMatchIn(t)) out += "Christmas"
        if (standupRe.containsMatchIn(t) && "Comedy" in out) out += "Stand-up"
        return out.toList()
    }

    fun liveGroup(category: String, title: String): String {
        val c = Normalizer.simplify(category)
        liveSynonyms.forEach { (re, g) -> if (re.containsMatchIn(c)) return g }
        val t = Normalizer.simplify(title)
        liveSynonyms.forEach { (re, g) -> if (re.containsMatchIn(t)) return g }
        return "Entertainment"
    }

    /** Merge TMDB genres in, and detect anime the provider mislabelled. */
    fun merge(base: List<String>, meta: Meta?): List<String> {
        if (meta == null || meta.genres.isEmpty()) return base
        val out = LinkedHashSet<String>()
        meta.genres.forEach { g ->
            out += when (g) {
                "Science Fiction", "Sci-Fi & Fantasy" -> "Sci-Fi"
                "Action & Adventure" -> "Action"
                "War & Politics" -> "War"
                "TV Movie", "Soap", "Talk", "News" -> "Drama"
                else -> g
            }
        }
        out += base
        if ("Animation" in out && meta.originalLanguage == "ja") out += "Anime"
        if ("Animation" in out && "Family" in out) out += "Kids"
        return out.toList()
    }

    private val christmasRe = Regex("""\b(christmas|xmas|weihnacht)\b""")
    private val standupRe = Regex("""\b(stand up|standup|live at)\b""")
}
