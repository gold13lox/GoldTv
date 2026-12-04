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

    // ---- parental filtering ----

    private val familyGenres = setOf("Animation", "Family", "Kids", "Anime")

    fun allowed(item: CatalogItem, p: Profile?): Boolean {
        if (p == null) return true
        if (item.adult && (p.hideAdult || p.isKid)) return false
        val g = genres(item)
        if (p.blockedGenres.isNotEmpty() && g.any { it in p.blockedGenres }) return false
        if (p.isKid) {
            return if (item.kind == Kind.LIVE) g.firstOrNull() == "Kids" else g.any { it in familyGenres }
        }
        return true
    }

    fun movies(p: Profile?) = catalog.movies.filter { allowed(it, p) }
    fun series(p: Profile?) = catalog.series.filter { allowed(it, p) }
    fun live(p: Profile?) = catalog.live.filter { allowed(it, p) }

    // ---- search ----

    private var indexBuiltFor: Catalog? = null
    private var index: List<Pair<CatalogItem, String>> = emptyList()

    fun search(query: String, p: Profile?): List<CatalogItem> {
        val c = catalog
        if (indexBuiltFor !== c) {
            index = (c.movies + c.series + c.live).map { it to Normalizer.simplify(it.title) }
            indexBuiltFor = c
        }
        return FuzzySearch.search(query, index) { it.second }.map { it.item.first }.filter { allowed(it, p) }
    }

    /** People whose name matches, from cached metadata casts. */
    fun searchPeople(query: String): List<PersonRef> {
        val q = Normalizer.simplify(query)
        if (q.length < 3) return emptyList()
        val tokens = q.split(' ')
        val seen = HashMap<String, PersonRef>()
        for (m in meta.all().values) for (person in m.cast + m.directors) {
            val n = Normalizer.simplify(person.name)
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
        for (item in c.movies + c.series) {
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
        val n = Normalizer.simplify(name)
        return (catalog.movies + catalog.series).filter { item ->
            val m = meta.get(item.key)
            item.cast.any { Normalizer.simplify(it) == n } || Normalizer.simplify(item.director ?: "") == n ||
                m?.cast?.any { Normalizer.simplify(it.name) == n } == true ||
                m?.directors?.any { Normalizer.simplify(it.name) == n } == true
        }.filter { allowed(it, p) }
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
            .filter { it.key != last.key && it.key !in watched }
            .map { it to (genres(it).count { x -> x in g } * 2 + sortValue(it) / 2) }
            .filter { it.second >= 2.0 }
            .sortedByDescending { it.second }
            .take(25).map { it.first }.toList()
        return if (picks.isEmpty()) null else Row("Because you watched ${last.title}", picks)
    }
}
