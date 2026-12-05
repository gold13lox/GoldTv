package app.reelbox.tv.data

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * Compact binary cache of the whole [Catalog] (replaces the old catalog JSON file).
 *
 * Opening a 100k-title library from JSON took many seconds on a Fire TV Stick at every cold start.
 * This format has a version header, a table for strings that repeat (categories, genres, cast,
 * the common start of stream and poster links) and variable-length numbers, so it is several times
 * smaller and much faster to read; repeated strings also share one object in memory.
 * Written atomically (see [DiskIo.writeAtomic]). Pure java.io: testable on any JVM.
 */
internal object CatalogCache {
    private const val MAGIC = 0x47544331 // "GTC1"
    /** Bump when the layout below changes: older files are then ignored and rebuilt from the playlist. */
    private const val VERSION = 1

    // Presence bits of the optional fields of an item.
    private const val F_YEAR = 1
    private const val F_POSTER = 1 shl 1
    private const val F_BACKDROP = 1 shl 2
    private const val F_PLOT = 1 shl 3
    private const val F_RATING = 1 shl 4
    private const val F_TMDB = 1 shl 5
    private const val F_EPG = 1 shl 6
    private const val F_NUMBER = 1 shl 7
    private const val F_DIRECTOR = 1 shl 8
    private const val F_ADULT = 1 shl 9
    private const val F_GENRES = 1 shl 10
    private const val F_SERIES_IDS = 1 shl 11
    private const val F_EPISODES = 1 shl 12
    private const val F_CAST = 1 shl 13
    private const val F_ARCHIVE = 1 shl 14
    private const val F_ADDED = 1 shl 15

    fun write(file: File, c: Catalog) {
        // Pass 1: collect the strings that repeat a lot.
        val table = StringTable()
        for (list in arrayOf(c.live, c.movies, c.series)) for (item in list) {
            item.poster?.let { table.id(head(it)) }
            item.backdrop?.let { table.id(head(it)) }
            for (g in item.genres) table.id(g)
            for (cat in item.categories) table.id(cat)
            for (p in item.cast) table.id(p)
            item.director?.let { table.id(it) }
            for (v in item.variants) { table.id(head(v.url)); table.id(v.category) }
            for (e in item.episodes) {
                e.still?.let { table.id(head(it)) }
                for (v in e.variants) { table.id(head(v.url)); table.id(v.category) }
            }
        }
        DiskIo.writeAtomic(file) { os ->
            val out = BinOut(os)
            out.int(MAGIC)
            out.int(VERSION)
            out.long(c.loadedAt)
            // Enum names, so a re-ordered enum in a later version can't silently change meanings.
            val qualities = Quality.entries
            out.uvar(qualities.size)
            for (q in qualities) out.str(q.name)
            table.write(out)
            for (list in arrayOf(c.live, c.movies, c.series)) {
                out.uvar(list.size)
                for (item in list) writeItem(out, table, item)
            }
            out.int(MAGIC) // end marker: a truncated file never passes for a complete one
            out.flush()
        }
    }

    /** Null when the file is missing, from another version, or damaged (a damaged file is deleted). */
    fun read(file: File): Catalog? {
        if (!file.exists()) return null
        return try {
            BufferedInputStream(FileInputStream(file), 1 shl 16).use { stream ->
                val inp = BinIn(stream)
                if (inp.int() != MAGIC || inp.int() != VERSION) throw IOException("Other cache version")
                val loadedAt = inp.long()
                val qualities = Array(inp.count(64)) {
                    val name = inp.str()
                    Quality.entries.firstOrNull { q -> q.name == name } ?: Quality.UNKNOWN
                }
                val strings = StringTable.read(inp)
                val live = readItems(inp, strings, qualities, Kind.LIVE)
                val movies = readItems(inp, strings, qualities, Kind.MOVIE)
                val series = readItems(inp, strings, qualities, Kind.SERIES)
                if (inp.int() != MAGIC) throw IOException("Truncated cache")
                Catalog(live, movies, series, loadedAt)
            }
        } catch (t: Throwable) {
            file.delete()
            null
        }
    }

    /** "http://host/live/user/pass/" of "http://host/live/user/pass/123.ts": shared by thousands of links. */
    private fun head(url: String): String {
        val i = url.lastIndexOf('/')
        return if (i < 0) "" else url.substring(0, i + 1)
    }

    private fun tail(url: String): String {
        val i = url.lastIndexOf('/')
        return if (i < 0) url else url.substring(i + 1)
    }

    private fun writeUrl(out: BinOut, table: StringTable, url: String) {
        out.uvar(table.id(head(url)))
        out.str(tail(url))
    }

    private fun readUrl(inp: BinIn, strings: Array<String>): String {
        val h = strings[inp.uvar()]
        val t = inp.str()
        return if (h.isEmpty()) t else h.plus(t)
    }

    private fun writeVariants(out: BinOut, table: StringTable, list: List<StreamVariant>) {
        out.uvar(list.size)
        for (v in list) {
            writeUrl(out, table, v.url)
            out.byte(v.quality.ordinal)
            out.str(v.rawName)
            out.uvar(table.id(v.category))
            val id = v.streamId
            out.bool(id != null)
            if (id != null) out.svar(id)
        }
    }

    private fun readVariants(inp: BinIn, strings: Array<String>, qualities: Array<Quality>): List<StreamVariant> {
        val n = inp.count(100_000)
        if (n == 0) return emptyList()
        val list = ArrayList<StreamVariant>(n)
        repeat(n) {
            val url = readUrl(inp, strings)
            val q = qualities.getOrElse(inp.byte()) { Quality.UNKNOWN }
            val raw = inp.str()
            val cat = strings[inp.uvar()]
            val id = if (inp.bool()) inp.svar() else null
            list += StreamVariant(url, q, raw, cat, id)
        }
        return list
    }

    private fun writeStrings(out: BinOut, table: StringTable, list: List<String>) {
        out.uvar(list.size)
        for (s in list) out.uvar(table.id(s))
    }

    private fun readStrings(inp: BinIn, strings: Array<String>): List<String> {
        val n = inp.count(100_000)
        return when (n) {
            0 -> emptyList()
            1 -> listOf(strings[inp.uvar()])
            else -> ArrayList<String>(n).also { l -> repeat(n) { l += strings[inp.uvar()] } }
        }
    }

    private fun writeItem(out: BinOut, table: StringTable, i: CatalogItem) {
        var flags = 0
        if (i.year != null) flags = flags or F_YEAR
        if (i.poster != null) flags = flags or F_POSTER
        if (i.backdrop != null) flags = flags or F_BACKDROP
        if (i.plot != null) flags = flags or F_PLOT
        if (i.providerRating != null) flags = flags or F_RATING
        if (i.tmdbId != null) flags = flags or F_TMDB
        if (i.epgId != null) flags = flags or F_EPG
        if (i.number != null) flags = flags or F_NUMBER
        if (i.director != null) flags = flags or F_DIRECTOR
        if (i.adult) flags = flags or F_ADULT
        if (i.genres.isNotEmpty()) flags = flags or F_GENRES
        if (i.seriesIds.isNotEmpty()) flags = flags or F_SERIES_IDS
        if (i.episodes.isNotEmpty()) flags = flags or F_EPISODES
        if (i.cast.isNotEmpty()) flags = flags or F_CAST
        if (i.archiveDays != 0) flags = flags or F_ARCHIVE
        if (i.added != 0L) flags = flags or F_ADDED
        out.uvar(flags)
        out.str(i.key)
        out.str(i.title)
        i.year?.let { out.svar(it) }
        i.poster?.let { writeUrl(out, table, it) }
        i.backdrop?.let { writeUrl(out, table, it) }
        i.plot?.let { out.str(it) }
        if (i.genres.isNotEmpty()) writeStrings(out, table, i.genres)
        i.providerRating?.let { out.double(it) }
        i.tmdbId?.let { out.svar(it) }
        writeVariants(out, table, i.variants)
        if (i.seriesIds.isNotEmpty()) {
            out.uvar(i.seriesIds.size)
            for (id in i.seriesIds) out.svar(id)
        }
        if (i.episodes.isNotEmpty()) {
            out.uvar(i.episodes.size)
            for (e in i.episodes) {
                out.str(e.id)
                out.svar(e.season)
                out.svar(e.number)
                out.str(e.title)
                out.bool(e.plot != null); e.plot?.let { out.str(it) }
                out.bool(e.still != null); e.still?.let { writeUrl(out, table, it) }
                out.bool(e.durationSecs != null); e.durationSecs?.let { out.svar(it) }
                out.bool(e.rating != null); e.rating?.let { out.double(it) }
                writeVariants(out, table, e.variants)
            }
        }
        writeStrings(out, table, i.categories)
        i.epgId?.let { out.str(it) }
        if (i.archiveDays != 0) out.svar(i.archiveDays)
        if (i.added != 0L) out.svarLong(i.added)
        i.number?.let { out.svar(it) }
        if (i.cast.isNotEmpty()) writeStrings(out, table, i.cast)
        i.director?.let { out.uvar(table.id(it)) }
    }

    private fun readItems(inp: BinIn, strings: Array<String>, qualities: Array<Quality>, kind: Kind): List<CatalogItem> {
        val n = inp.count()
        val list = ArrayList<CatalogItem>(n)
        repeat(n) {
            val flags = inp.uvar()
            val key = inp.str()
            val title = inp.str()
            val year = if (flags and F_YEAR != 0) inp.svar() else null
            val poster = if (flags and F_POSTER != 0) readUrl(inp, strings) else null
            val backdrop = if (flags and F_BACKDROP != 0) readUrl(inp, strings) else null
            val plot = if (flags and F_PLOT != 0) inp.str() else null
            val genres = if (flags and F_GENRES != 0) readStrings(inp, strings) else emptyList()
            val rating = if (flags and F_RATING != 0) inp.double() else null
            val tmdb = if (flags and F_TMDB != 0) inp.svar() else null
            val variants = readVariants(inp, strings, qualities)
            val seriesIds = if (flags and F_SERIES_IDS != 0) List(inp.count(100_000)) { inp.svar() } else emptyList()
            val episodes = if (flags and F_EPISODES != 0) {
                val en = inp.count(1_000_000)
                val eps = ArrayList<Episode>(en)
                repeat(en) {
                    val id = inp.str()
                    val season = inp.svar()
                    val number = inp.svar()
                    val etitle = inp.str()
                    val eplot = if (inp.bool()) inp.str() else null
                    val still = if (inp.bool()) readUrl(inp, strings) else null
                    val dur = if (inp.bool()) inp.svar() else null
                    val erating = if (inp.bool()) inp.double() else null
                    eps += Episode(id, season, number, etitle, eplot, still, dur, erating, readVariants(inp, strings, qualities))
                }
                eps
            } else emptyList()
            val categories = readStrings(inp, strings)
            val epg = if (flags and F_EPG != 0) inp.str() else null
            val archive = if (flags and F_ARCHIVE != 0) inp.svar() else 0
            val added = if (flags and F_ADDED != 0) inp.svarLong() else 0L
            val number = if (flags and F_NUMBER != 0) inp.svar() else null
            val cast = if (flags and F_CAST != 0) readStrings(inp, strings) else emptyList()
            val director = if (flags and F_DIRECTOR != 0) strings[inp.uvar()] else null
            list += CatalogItem(
                key = key, kind = kind, title = title, year = year, poster = poster, backdrop = backdrop, plot = plot,
                genres = genres, providerRating = rating, tmdbId = tmdb, variants = variants, seriesIds = seriesIds,
                episodes = episodes, categories = categories, epgId = epg, archiveDays = archive,
                adult = flags and F_ADULT != 0, added = added, number = number, cast = cast, director = director,
            )
        }
        return list
    }
}
