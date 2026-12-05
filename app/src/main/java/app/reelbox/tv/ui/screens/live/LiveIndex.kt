package app.reelbox.tv.ui.screens.live

import app.reelbox.tv.data.BinIn
import app.reelbox.tv.data.BinOut
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.DiskIo
import app.reelbox.tv.data.StringTable
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * Everything Live TV works out about each channel of a playlist: its country, type and sport
 * ([Countries], [ChannelTypes]), whether it is a separator/placeholder entry, and its place in the
 * smart network order ([ChannelOrder]).
 *
 * Working this out takes dozens of regular expressions per channel: seconds for a big playlist on a
 * Fire TV Stick. It used to be redone at every app start and again when Live TV opened. Now it is
 * done once per playlist, in the background right after the playlist loads, and kept on disk
 * ([LiveIndexStore]); later starts just read it back.
 */
internal class LiveIndex(
    /** The catalog's live list this index describes (compared by identity). */
    val live: List<CatalogItem>,
    val places: Map<String, Countries.Place>,
    /** Keys of separator / placeholder entries, left out of Live TV. */
    val junk: Set<String>,
    /** key → position in the smart network order. */
    val smart: Map<String, Int>,
)

internal object LiveIndexStore {
    private const val MAGIC = 0x47544C31 // "GTL1"
    /**
     * Bump whenever the sorting rules change (anything in [Countries], [ChannelTypes] or
     * [ChannelOrder]): indexes saved by an older build are then worked out again.
     */
    private const val RULES_VERSION = 3
    private const val FILE_NAME = "live_index.bin"

    /** Where the index is kept (the app's files directory); null = memory only. Set once at start-up. */
    @Volatile var dir: File? = null

    @Volatile private var current: LiveIndex? = null
    private val lock = Any()

    /** The index for exactly this list if it is already in memory. Never blocks. */
    fun peek(live: List<CatalogItem>): LiveIndex? = current?.takeIf { it.live === live }

    /** Whatever index is in memory (for lookups by channel key). Never blocks. */
    fun latest(): LiveIndex? = current

    /**
     * The index for [live]: from memory, else from disk, else worked out now (and saved).
     * Blocking and possibly slow: never call it on the main thread.
     */
    fun get(live: List<CatalogItem>): LiveIndex {
        peek(live)?.let { return it }
        synchronized(lock) {
            peek(live)?.let { return it }
            val sig = signature(live)
            val file = dir?.let { File(it, FILE_NAME) }
            val index = file?.let { read(it, live, sig) } ?: compute(live).also { fresh ->
                if (file != null) runCatching { write(file, fresh, sig) }
            }
            current = index
            return index
        }
    }

    internal fun compute(live: List<CatalogItem>): LiveIndex {
        val places = runCatching { Countries.places(live) }.getOrElse { emptyMap() }
        val analysis = runCatching { ChannelOrder.analyse(live) }.getOrElse { ChannelOrder.Analysis(emptySet(), emptyMap()) }
        return LiveIndex(live, places, analysis.junk, analysis.smart)
    }

    /**
     * Fingerprint of everything the rules look at (names, folders, the app's genre guess, whether there
     * is a stream), in playlist order. A refreshed playlist with the same channels gives the same value.
     */
    internal fun signature(live: List<CatalogItem>): Long {
        var h = live.size.toLong()
        for (c in live) {
            var x = c.key.hashCode().toLong()
            x = x * 31 + c.title.hashCode()
            for (cat in c.categories) x = x * 31 + cat.hashCode()
            x = x * 31 + (c.genres.firstOrNull()?.hashCode() ?: 0)
            val v = c.variants.firstOrNull()
            x = x * 31 + (v?.rawName?.hashCode() ?: 0)
            x = x * 31 + (if (c.variants.isNotEmpty() && c.variants.all { it.url.isBlank() || !it.url.contains("://") }) 1 else 0)
            h = h * -7046029254386353131L + x
        }
        return h
    }

    internal fun write(file: File, index: LiveIndex, sig: Long) {
        val live = index.live
        val table = StringTable()
        for (c in live) {
            val p = index.places[c.key] ?: continue
            table.id(p.country); table.id(p.sub); p.sport?.let { table.id(it) }
        }
        DiskIo.writeAtomic(file) { os ->
            val out = BinOut(os)
            out.int(MAGIC)
            out.int(RULES_VERSION)
            out.long(sig)
            out.uvar(live.size)
            table.write(out)
            for (c in live) {
                val p = index.places[c.key]
                // 0 = no place; otherwise table id + 1.
                out.uvar(if (p == null) 0 else table.id(p.country) + 1)
                if (p != null) {
                    out.uvar(table.id(p.sub))
                    out.uvar(p.sport?.let { table.id(it) + 1 } ?: 0)
                }
                out.bool(c.key in index.junk)
                out.uvar((index.smart[c.key] ?: -1) + 1)
            }
            out.int(MAGIC)
            out.flush()
        }
    }

    /** Null unless the file was written by these rules for exactly these channels. */
    internal fun read(file: File, live: List<CatalogItem>, sig: Long): LiveIndex? {
        if (!file.exists()) return null
        return try {
            BufferedInputStream(FileInputStream(file), 1 shl 16).use { stream ->
                val inp = BinIn(stream)
                if (inp.int() != MAGIC || inp.int() != RULES_VERSION) return null
                if (inp.long() != sig || inp.uvar() != live.size) return null
                val strings = StringTable.read(inp)
                // One Place object per distinct (country, type, sport), shared by all its channels.
                val shared = HashMap<Long, Countries.Place>()
                val places = HashMap<String, Countries.Place>(live.size * 4 / 3 + 16)
                val junk = HashSet<String>()
                val smart = HashMap<String, Int>(live.size * 4 / 3 + 16)
                for (c in live) {
                    val country = inp.uvar()
                    if (country != 0) {
                        val sub = inp.uvar()
                        val sport = inp.uvar()
                        val id = (country.toLong() shl 42) or (sub.toLong() shl 21) or sport.toLong()
                        places[c.key] = shared.getOrPut(id) {
                            Countries.Place(strings[country - 1], strings[sub], if (sport == 0) null else strings[sport - 1])
                        }
                    }
                    if (inp.bool()) junk += c.key
                    val pos = inp.uvar() - 1
                    if (pos >= 0 && !smart.containsKey(c.key)) smart[c.key] = pos
                }
                if (inp.int() != MAGIC) throw IOException("Truncated live index")
                LiveIndex(live, places, junk, smart)
            }
        } catch (t: Throwable) {
            file.delete()
            null
        }
    }
}
