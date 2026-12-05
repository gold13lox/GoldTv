package app.reelbox.tv.data

/**
 * Read-side helpers that combine the playlist, metadata and the current profile:
 * effective genres/ratings, parental filtering, and the home-screen rows.
 */
class Library(
    private val catalogRepo: CatalogRepository,
    private val meta: MetadataRepo,
    private val store: UserStore,
) {
    val catalog: Catalog get() = catalogRepo.catalog.value

    // ---- effective values (metadata wins over provider) ----

    fun genres(item: CatalogItem): List<String> = GenreClassifier.merge(item.genres, meta.get(item.key))
    fun poster(item: CatalogItem): String? = meta.get(item.key)?.poster ?: item.poster
    fun backdrop(item: CatalogItem): String? = meta.get(item.key)?.backdrop ?: item.backdrop ?: poster(item)
    fun plot(item: CatalogItem): String? = meta.get(item.key)?.overview ?: item.plot
    fun year(item: CatalogItem): Int? = item.year ?: meta.get(item.key)?.year

    data class Rating(val value: Double, val source: String)

    /** IMDb if known, then TMDB, then whatever the provider says. */
    fun rating(item: CatalogItem): Rating? {
        val m = meta.get(item.key)
        return m?.imdb?.let { Rating(it, "IMDb") }
            ?: m?.tmdb?.let { Rating(it, "TMDB") }
            ?: item.providerRating?.let { Rating(if (it > 10) it / 10 else it, "Rating") }
    }

    fun sortValue(item: CatalogItem): Double = rating(item)?.value ?: 0.0

    /**
     * How good a title really is, 0–10, ignoring the provider's own order (providers push
     * whatever is new or paid-for to the top). Blends IMDb, Rotten Tomatoes and TMDB, and
     * shrinks ratings that come from only a few TMDB votes towards an average 6.0, so an
     * obscure title with five 10/10 votes doesn't beat a real classic. 0 = no real data.
     */
    fun quality(item: CatalogItem): Double {
        val m = meta.get(item.key) ?: return 0.0
        var sum = 0.0
        var w = 0.0
        m.imdb?.let { sum += it * 1.0; w += 1.0 }
        m.rottenTomatoes?.let { sum += (it / 10.0) * 0.6; w += 0.6 }
        m.tmdb?.let { t ->
            val votes = m.tmdbVotes
            val shrunk = if (votes > 0) (t * votes + 6.0 * 150) / (votes + 150) else t
            val weight = if (m.imdb != null) 0.4 else if (votes in 1..49) 0.3 else 0.8
            sum += shrunk * weight; w += weight
        }
        return if (w == 0.0) 0.0 else sum / w
    }

    /** Streaming services for this title: TMDB data plus the provider's own category name. */
    fun services(item: CatalogItem): List<String> {
        val fromMeta = meta.get(item.key)?.services ?: emptyList()
        val fromCats = item.categories.mapNotNull { Services.fromCategory(it) }
        return if (fromCats.isEmpty()) fromMeta else (fromMeta + fromCats).distinct()
    }

    /** Has a rating from a real source (IMDb/RT, or TMDB with enough votes). */
    fun wellRated(item: CatalogItem): Boolean {
        val m = meta.get(item.key) ?: return false
        return m.imdb != null || m.rottenTomatoes != null || (m.tmdb != null && (m.tmdbVotes == 0 || m.tmdbVotes >= 50))
    }

    // ---- language (English first, see [LanguageDetect]) ----

    /** Provider-side language per title and per category name; cleared when the playlist changes. */
    @Volatile private var langCatalog: Catalog? = null
    private val providerLang = java.util.concurrent.ConcurrentHashMap<String, LanguageDetect.Signal>()
    private val categoryLang = java.util.concurrent.ConcurrentHashMap<String, LanguageDetect.Signal>()

    private fun providerLanguage(item: CatalogItem): LanguageDetect.Signal {
        val c = catalog
        if (langCatalog !== c) { providerLang.clear(); langCatalog = c }
        providerLang[item.key]?.let { return it }
        val raw = item.variants.map { it.rawName } +
            (item.episodes.firstOrNull()?.variants?.map { it.rawName } ?: emptyList())
        val s = LanguageDetect.provider(item.title, item.categories, raw) { cat ->
            categoryLang[cat] ?: LanguageDetect.category(cat).also { categoryLang[cat] = it }
        }
        providerLang[item.key] = s
        return s
    }

    /** English-language title (TMDB original language first, then the provider's tags, then the script of the title). */
    fun isEnglish(item: CatalogItem): Boolean {
        val m = meta.get(item.key)
        return LanguageDetect.isEnglish(item.title, m?.originalLanguage, m?.spokenLanguages ?: emptyList(), providerLanguage(item))
    }

    /** Rating from a source with enough votes to trust: IMDb, or TMDB with ≥ 500 votes. */
    private fun solidRating(m: Meta): Boolean =
        (m.imdb != null && (m.imdbVotes == 0 || m.imdbVotes >= 3000)) || (m.tmdb != null && m.tmdbVotes >= 500)

    /** Internationally acclaimed (Parasite, Amélie, Spirited Away…): shown in the main rows whatever the language. */
    fun acclaimed(item: CatalogItem): Boolean {
        val m = meta.get(item.key) ?: return false
        return solidRating(m) && quality(item) >= 7.5
    }

    /** May appear in recommendation rows: English, or acclaimed in any language. Everything stays in search and the grid. */
    fun recommendable(item: CatalogItem): Boolean = isEnglish(item) || acclaimed(item)

    // ---- parental filtering ----

    private val familyGenres = setOf("Animation", "Family", "Kids", "Anime")

    fun allowed(item: CatalogItem, p: Profile?): Boolean {
        if (p == null) return true
        if (item.adult && (p.hideAdult || p.isKid)) return false
        // Nothing else to check for an ordinary profile: skip working out the genres of every title.
        if (!p.isKid && p.blockedGenres.isEmpty()) return true
        val g = genres(item)
        if (p.blockedGenres.isNotEmpty() && g.any { it in p.blockedGenres }) return false
        if (p.isKid) {
            return if (item.kind == Kind.LIVE) g.firstOrNull() == "Kids" else g.any { it in familyGenres }
        }
        return true
    }

    fun movies(p: Profile?) = catalog.movies.filter { allowed(it, p) }
    fun series(p: Profile?) = catalog.series.filter { allowed(it, p) }
    /** Live channels [p] may see. Without restrictions this is the catalog's own list (no 10k+ copy on the main thread). */
    fun live(p: Profile?): List<CatalogItem> {
        val all = catalog.live
        if (p == null || (!p.isKid && !p.hideAdult && p.blockedGenres.isEmpty())) return all
        return all.filter { allowed(it, p) }
    }

    // ---- search ----

    /** Search index for one catalog; swapped atomically so concurrent searches never see a half-built one. */
    private class SearchIndex(val catalog: Catalog, val entries: List<Pair<CatalogItem, String>>)
    @Volatile private var searchIndex: SearchIndex? = null

    fun search(query: String, p: Profile?): List<CatalogItem> {
        val c = catalog
        val idx = searchIndex?.takeIf { it.catalog === c } ?: run {
            val entries = ArrayList<Pair<CatalogItem, String>>(c.movies.size + c.series.size + c.live.size)
            for (list in arrayOf(c.movies, c.series, c.live)) for (item in list) entries += item to FastText.simplify(item.title)
            SearchIndex(c, entries).also { searchIndex = it }
        }
        return FuzzySearch.search(query, idx.entries) { it.second }.map { it.item.first }.filter { allowed(it, p) }
    }

    /** People whose name matches, from cached metadata casts. */
    fun searchPeople(query: String): List<PersonRef> {
        val q = FastText.simplify(query)
        if (q.length < 3) return emptyList()
        val tokens = q.split(' ')
        val seen = HashMap<String, PersonRef>()
        for (m in meta.all().values) for (person in m.cast + m.directors) {
            val n = FastText.simplify(person.name)
            if (n !in seen && FuzzySearch.score(q, tokens, n) > 0.8) seen[n] = person
            if (seen.size >= 20) return seen.values.toList()
        }
        return seen.values.toList()
    }

    // ---- people ----

    /** Titles in YOUR playlist for a person: by TMDB id when known, otherwise by title+year. */
    fun itemsForCredits(credits: List<Credit>, p: Profile?): List<CatalogItem> {
        val c = catalog
        val byTmdb = HashMap<String, CatalogItem>()
        for (list in arrayOf(c.movies, c.series)) for (item in list) {
            val id = meta.get(item.key)?.tmdbId ?: item.tmdbId ?: continue
            byTmdb["${if (item.kind == Kind.SERIES) "tv" else "movie"}:$id"] = item
        }
        val out = LinkedHashSet<CatalogItem>()
        for (cr in credits) {
            val hit = byTmdb["${cr.mediaType}:${cr.tmdbId}"]
                ?: c.byKey[Normalizer.key(if (cr.mediaType == "tv") Kind.SERIES else Kind.MOVIE, cr.title, cr.year)]
                ?: c.byKey[Normalizer.key(if (cr.mediaType == "tv") Kind.SERIES else Kind.MOVIE, cr.title, null)]
            if (hit != null) out += hit
        }
        return out.filter { allowed(it, p) }.sortedByDescending { year(it) ?: 0 }
    }

    /** Fallback without TMDB: match by cast/director names from provider or cached metadata. */
    fun itemsForName(name: String, p: Profile?): List<CatalogItem> {
        val n = FastText.simplify(name)
        if (n.isEmpty()) return emptyList()
        // Runs over the whole library (sometimes from the UI thread): regex-free matching keeps it quick.
        fun same(other: String?) = other != null && FastText.simplify(other) == n
        val c = catalog
        val out = ArrayList<CatalogItem>()
        for (list in arrayOf(c.movies, c.series)) for (item in list) {
            val m = meta.get(item.key)
            val hit = item.cast.any { same(it) } || same(item.director) ||
                m?.cast?.any { same(it.name) } == true ||
                m?.directors?.any { same(it.name) } == true
            if (hit && allowed(item, p)) out += item
        }
        return out
    }

    // ---- home rows ----

    data class Row(val title: String, val items: List<CatalogItem>, val numbered: Boolean = false)

    fun continueWatching(profileId: String): List<CatalogItem> {
        val d = store.data(profileId)
        return d.history.values
            .filter { e -> e.episodeId != null || e.fraction in 0.02f..0.92f }
            .sortedByDescending { it.updatedAt }
            .mapNotNull { catalog.byKey[it.itemKey] }
            .filter { it.kind != Kind.LIVE }
            .take(20)
    }

    fun favorites(profileId: String): List<CatalogItem> =
        store.data(profileId).favorites.mapNotNull { catalog.byKey[it] }

    fun topRated(items: List<CatalogItem>, n: Int = 30) =
        items.filter { rating(it) != null }.sortedByDescending { sortValue(it) }.take(n)

    fun recentlyAdded(items: List<CatalogItem>, n: Int = 30) = items.sortedByDescending { it.added }.take(n)

    fun byGenre(items: List<CatalogItem>, genre: String) = items.filter { genre in genres(it) }

    /** "Because you watched X": same genres, weighted by overlap and rating. */
    fun becauseYouWatched(profileId: String, p: Profile?): Row? {
        val last = store.data(profileId).history.values.sortedByDescending { it.updatedAt }
            .firstNotNullOfOrNull { catalog.byKey[it.itemKey]?.takeIf { i -> i.kind != Kind.LIVE } } ?: return null
        val g = genres(last).toSet()
        if (g.isEmpty()) return null
        val watched = store.data(profileId).history.keys
        val pool = (if (last.kind == Kind.SERIES) series(p) else movies(p)) + (if (last.kind == Kind.SERIES) movies(p) else series(p))
        val picks = pool.asSequence()
            .filter { it.key != last.key && it.key !in watched && recommendable(it) }
            .map { it to (genres(it).count { x -> x in g } * 2 + sortValue(it) / 2) }
            .filter { it.second >= 2.0 }
            .sortedByDescending { it.second }
            .take(25).map { it.first }.toList()
        return if (picks.isEmpty()) null else Row("Because you watched ${last.title}", picks)
    }
}
