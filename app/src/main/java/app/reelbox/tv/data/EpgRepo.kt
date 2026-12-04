package app.reelbox.tv.data

import android.content.Context
import android.util.Xml
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.IdentityHashMap
import java.util.TimeZone
import java.util.zip.GZIPInputStream
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * XMLTV guide. Programmes are stored by catalog channel key, matched by tvg-id / epg_channel_id,
 * falling back to the channel's display name.
 *
 * Built for weak TV sticks: the XMLTV file (plain or .gz) is streamed through XmlPullParser, only
 * channels in the playlist and only a time window (catch-up days back … 2 days ahead) are kept,
 * and the result is cached on disk in a compact binary file. A cached guide is shown immediately;
 * the download only happens when it is older than 6 h (checked hourly while the app runs).
 */
class EpgRepo(private val context: Context) {

    /** channel key → programmes sorted by start time (never overlapping duplicates). */
    val guide = MutableStateFlow<Map<String, List<Programme>>>(emptyMap())
    val loading = MutableStateFlow(false)
    /** Last result in plain words, shown in Settings and on the TV Guide ("Couldn't download…", "Matched 812 channels"). */
    val status = MutableStateFlow<String?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var lastUrl: String? = null
    @Volatile private var lastChannels: List<CatalogItem> = emptyList()
    /** Which guide URL / channel set the data in [guide] belongs to, and when it was downloaded. */
    @Volatile private var loadedUrl: String? = null
    @Volatile private var loadedSig: Long = 0
    @Volatile private var fetchedAt: Long = 0
    private var autoRefresh: Job? = null

    private fun cacheFile(url: String) = File(context.filesDir, "epg_${url.hashCode().toUInt()}.bin")

    suspend fun load(url: String, channels: List<CatalogItem>, force: Boolean = false) {
        if (url.isBlank() || channels.isEmpty()) return
        lastUrl = url
        lastChannels = channels
        withContext(Dispatchers.IO) { lock.withLock { loadLocked(url, channels, force) } }
        startAutoRefresh()
    }

    /**
     * The playlist changed (e.g. after a background catalog refresh). Re-downloads the guide only if
     * the set of channels differs from the one the cached guide was built for.
     */
    fun onChannelsChanged(url: String, channels: List<CatalogItem>) {
        if (url.isBlank() || channels.isEmpty()) return
        if (lastUrl == null) return // guide never requested (no EPG configured, or not loaded yet)
        lastUrl = url
        lastChannels = channels
        scope.launch { lock.withLock { loadLocked(url, channels, false) } }
    }

    /** While the app stays open (TV left on for days), keep the guide from running out. */
    private fun startAutoRefresh() {
        if (autoRefresh?.isActive == true) return
        autoRefresh = scope.launch {
            while (isActive) {
                delay(3600_000L)
                val u = lastUrl ?: continue
                lock.withLock { loadLocked(u, lastChannels, false) }
            }
        }
    }

    private suspend fun loadLocked(url: String, channels: List<CatalogItem>, force: Boolean) {
        val sig = signature(channels)
        val file = cacheFile(url)

        if (loadedUrl != url) {
            // Show what's on disk right away, even if it's old; refresh below if needed.
            val cached = readCache(file, url)
            if (cached != null) {
                guide.value = cached.data
                loadedUrl = url
                loadedSig = cached.sig
                fetchedAt = cached.savedAt
            } else if (loadedUrl != null) {
                guide.value = emptyMap()
                loadedUrl = null
            }
        }

        val age = System.currentTimeMillis() - fetchedAt
        val fresh = loadedUrl == url && loadedSig == sig && age in 0 until MAX_AGE_MS
        if (fresh && !force) return

        loading.value = true
        try {
            val ctx = coroutineContext
            val result = DiskIo.lowPriority {
                Net.open(url).use { resp -> parse(resp.body!!.byteStream(), channels, ctx) }
            }
            ctx.ensureActive()
            status.value = if (result.isEmpty())
                "The guide downloaded, but none of its channels matched your playlist's channels. Ask your provider for the guide link that goes with this playlist."
            else "Guide loaded for ${result.size} channels at ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())}."
            if (result.isEmpty() && guide.value.isNotEmpty() && loadedUrl == url) return // keep what we had
            val now = System.currentTimeMillis()
            guide.value = result
            loadedUrl = url
            loadedSig = sig
            fetchedAt = now
            runCatching { writeCache(file, url, sig, now, result) }
            cleanupOldFiles(file)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            // Guide is optional; keep whatever we had, but say what went wrong.
            val m = t.message.orEmpty()
            status.value = when {
                m.contains("HTTP", true) || Regex("""\b[45]\d\d\b""").containsMatchIn(m) -> "Couldn't download the guide ($m). Check the link."
                t is java.net.UnknownHostException -> "Couldn't reach the guide's server. Check the link (and NordVPN)."
                t is java.net.SocketTimeoutException -> "The guide's server took too long to answer. Try again later."
                else -> "Couldn't read the guide: ${m.ifBlank { t.javaClass.simpleName }.take(120)}"
            }
        } finally {
            loading.value = false
        }
    }

    // ---------------------------------------------------------------- parsing

    private fun parse(raw: InputStream, channels: List<CatalogItem>, ctx: CoroutineContext): Map<String, List<Programme>> {
        // Playlist channels by lower-cased tvg-id and by simplified name (several channels may share one).
        val byId = HashMap<String, MutableList<String>>()
        val byName = HashMap<String, MutableList<String>>()
        var maxArchive = 0
        for (c in channels) {
            c.epgId?.let { byId.getOrPut(it.lowercase()) { ArrayList(1) } += c.key }
            byName.getOrPut(FastText.simplify(c.title)) { ArrayList(1) } += c.key
            if (c.archiveDays > maxArchive) maxArchive = c.archiveDays
        }

        val buffered = BufferedInputStream(raw, 1 shl 16)
        buffered.mark(2)
        val gz = buffered.read() == 0x1f && buffered.read() == 0x8b
        buffered.reset()
        val input: InputStream = if (gz) GZIPInputStream(buffered, 1 shl 16) else buffered

        val now = System.currentTimeMillis()
        val from = now - backDays(maxArchive) * DAY_MS
        val to = now + 2 * DAY_MS
        val tz = TimeZone.getDefault()
        val strings = Interner(4096)

        // XMLTV channel id → catalog keys (null = known not to be in the playlist).
        val resolved = HashMap<String, List<String>?>()
        fun resolve(xmlId: String): List<String>? =
            if (resolved.containsKey(xmlId)) resolved[xmlId]
            else byId[xmlId.lowercase()].also { resolved[xmlId] = it }

        val perXmlId = HashMap<String, ArrayList<Programme>>()
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(input, null)

        val text = StringBuilder()
        var collecting = false
        var channelId: String? = null      // inside <channel> that still needs a name match
        var progList: ArrayList<Programme>? = null // inside a <programme> we keep
        var start = 0L
        var stop = 0L
        var title: String? = null
        var desc: String? = null
        var count = 0

        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "programme" -> {
                        count++
                        if ((count and 0x3FF) == 0) ctx.ensureActive()
                        progList = null
                        val ch = p.getAttributeValue(null, "channel")
                        if (ch != null && resolve(ch) != null) {
                            start = parseXmltvTime(p.getAttributeValue(null, "start"), tz)
                            stop = parseXmltvTime(p.getAttributeValue(null, "stop"), tz)
                            if (start != INVALID && stop != INVALID && stop > from && start < to && stop > start) {
                                progList = perXmlId.getOrPut(ch) { ArrayList() }
                                title = null
                                desc = null
                            }
                        }
                    }
                    "title" -> if (progList != null && title == null) { text.setLength(0); collecting = true }
                    "desc" -> if (progList != null && desc == null) { text.setLength(0); collecting = true }
                    "channel" -> {
                        val id = p.getAttributeValue(null, "id")
                        // Already matched by tvg-id? Then its display names don't matter.
                        channelId = if (id != null && resolve(id) == null) id else null
                    }
                    "display-name" -> if (channelId != null) { text.setLength(0); collecting = true }
                }
                XmlPullParser.TEXT -> if (collecting) text.append(p.text)
                XmlPullParser.END_TAG -> {
                    when (p.name) {
                        "title" -> if (collecting && progList != null) title = strings.of(text.toString().trim().take(MAX_TITLE))
                        "desc" -> if (collecting && progList != null) desc = text.toString().trim().take(MAX_DESC).ifEmpty { null }
                        "display-name" -> {
                            val id = channelId
                            if (collecting && id != null) {
                                byName[FastText.simplify(text.toString())]?.let { keys ->
                                    resolved[id] = keys
                                    channelId = null
                                }
                            }
                        }
                        "channel" -> channelId = null
                        "programme" -> {
                            progList?.add(Programme(start, stop, title ?: "", desc))
                            progList = null
                        }
                    }
                    collecting = false
                }
            }
            ev = p.next()
        }

        // Sort, drop duplicate slots, and share one list between catalog channels with the same guide id.
        val out = HashMap<String, List<Programme>>()
        for ((xmlId, list) in perXmlId) {
            val keys = resolved[xmlId] ?: continue
            val clean = tidy(list)
            if (clean.isEmpty()) continue
            for (k in keys) {
                val prev = out[k]
                if (prev == null || prev.size < clean.size) out[k] = clean
            }
        }
        return out
    }

    /** Sorted by start, one programme per start time, compact backing array. */
    private fun tidy(list: ArrayList<Programme>): List<Programme> {
        list.sortBy { it.start }
        val out = ArrayList<Programme>(list.size)
        for (pr in list) {
            val last = out.lastOrNull()
            if (last != null && last.start == pr.start) continue
            out += pr
        }
        out.trimToSize()
        return out
    }

    // ---------------------------------------------------------------- lookups

    fun programmes(channelKey: String): List<Programme> = guide.value[channelKey] ?: emptyList()

    /** O(log n): binary search over the start-sorted list. */
    fun nowAndNext(channelKey: String, at: Long = System.currentTimeMillis()): Pair<Programme?, Programme?> {
        val list = programmes(channelKey)
        if (list.isEmpty()) return null to null
        val i = lastStartingAtOrBefore(list, at)
        if (i >= 0) {
            if (at < list[i].stop) return list[i] to list.getOrNull(i + 1)
            // An earlier, longer programme may still be running if the guide has overlaps.
            if (i > 0 && at < list[i - 1].stop) return list[i - 1] to list[i]
        }
        return null to list.getOrNull(i + 1)
    }

    /** Programmes overlapping [from, to), found by binary search. */
    fun programmesBetween(channelKey: String, from: Long, to: Long): List<Programme> {
        val list = programmes(channelKey)
        if (list.isEmpty() || to <= from) return emptyList()
        var i = lastStartingAtOrBefore(list, from).coerceAtLeast(0)
        if (i > 0 && list[i - 1].stop > from) i-- // overlap safety
        val out = ArrayList<Programme>()
        while (i < list.size && list[i].start < to) {
            if (list[i].stop > from) out += list[i]
            i++
        }
        return out
    }

    private fun lastStartingAtOrBefore(list: List<Programme>, at: Long): Int {
        var lo = 0
        var hi = list.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].start <= at) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        return found
    }

    // ---------------------------------------------------------------- disk cache

    private class Cached(val sig: Long, val savedAt: Long, val data: Map<String, List<Programme>>)

    /**
     * Binary layout: magic, version, url hash, channel signature, saved-at, title table, then one block
     * per distinct programme list with the channel keys that share it.
     */
    private fun writeCache(file: File, url: String, sig: Long, savedAt: Long, data: Map<String, List<Programme>>) {
        val groups = IdentityHashMap<List<Programme>, MutableList<String>>()
        for ((k, v) in data) groups.getOrPut(v) { ArrayList(1) } += k
        val titleIndex = HashMap<String, Int>()
        val titles = ArrayList<String>()
        for (list in groups.keys) for (pr in list) {
            if (!titleIndex.containsKey(pr.title)) { titleIndex[pr.title] = titles.size; titles += pr.title }
        }
        DiskIo.writeAtomic(file) { os ->
            val out = DataOutputStream(os)
            out.writeInt(MAGIC)
            out.writeInt(VERSION)
            out.writeInt(url.hashCode())
            out.writeLong(sig)
            out.writeLong(savedAt)
            out.writeInt(titles.size)
            for (t in titles) out.writeStr(t)
            out.writeInt(groups.size)
            for ((list, keys) in groups) {
                out.writeInt(keys.size)
                for (k in keys) out.writeStr(k)
                out.writeInt(list.size)
                for (pr in list) {
                    out.writeLong(pr.start)
                    out.writeInt(((pr.stop - pr.start) / 1000).toInt())
                    out.writeInt(titleIndex[pr.title]!!)
                    val d = pr.desc
                    out.writeBoolean(d != null)
                    if (d != null) out.writeStr(d)
                }
            }
            out.flush()
        }
    }

    private fun readCache(file: File, url: String): Cached? {
        if (!file.exists()) return null
        return try {
            DataInputStream(BufferedInputStream(FileInputStream(file), 1 shl 16)).use { inp ->
                if (inp.readInt() != MAGIC || inp.readInt() != VERSION || inp.readInt() != url.hashCode()) return null
                val sig = inp.readLong()
                val savedAt = inp.readLong()
                val titles = Array(inp.readInt()) { inp.readStr() }
                val minStop = System.currentTimeMillis() - MAX_BACK_DAYS * DAY_MS
                val data = HashMap<String, List<Programme>>()
                repeat(inp.readInt()) {
                    val keys = List(inp.readInt()) { inp.readStr() }
                    val n = inp.readInt()
                    val list = ArrayList<Programme>(n)
                    repeat(n) {
                        val start = inp.readLong()
                        val stop = start + inp.readInt() * 1000L
                        val title = titles[inp.readInt()]
                        val desc = if (inp.readBoolean()) inp.readStr() else null
                        if (stop > minStop) list += Programme(start, stop, title, desc)
                    }
                    list.trimToSize()
                    if (list.isNotEmpty()) for (k in keys) data[k] = list
                }
                Cached(sig, savedAt, data)
            }
        } catch (t: Throwable) {
            file.delete()
            null
        }
    }

    /** Removes caches for other guide URLs and the old JSON cache from earlier versions. */
    private fun cleanupOldFiles(keep: File) {
        runCatching {
            File(context.filesDir, "epg.json").delete()
            context.filesDir.listFiles()?.forEach { f ->
                if (f.name.startsWith("epg_") && f.name.endsWith(".bin") && f.name != keep.name) f.delete()
            }
        }
    }

    private fun DataOutputStream.writeStr(s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        writeInt(b.size)
        write(b)
    }

    private fun DataInputStream.readStr(): String {
        val n = readInt()
        if (n < 0 || n > 1 shl 20) throw java.io.IOException("Bad string length")
        val b = ByteArray(n)
        readFully(b)
        return String(b, Charsets.UTF_8)
    }

    /** Order-independent fingerprint of the playlist's channels (keys, guide ids, catch-up window). */
    private fun signature(channels: List<CatalogItem>): Long {
        var h = channels.size.toLong()
        var maxArchive = 0
        for (c in channels) {
            val x = c.key.hashCode().toLong() * 31 + (c.epgId?.hashCode() ?: 0)
            h += x * -7046029254386353131L
            if (c.archiveDays > maxArchive) maxArchive = c.archiveDays
        }
        return h * 31 + backDays(maxArchive)
    }

    private fun backDays(maxArchive: Int): Long = maxArchive.coerceIn(1, MAX_BACK_DAYS.toInt()).toLong()

    internal companion object {
        const val MAX_AGE_MS = 6 * 3600_000L
        const val DAY_MS = 86_400_000L
        const val MAX_BACK_DAYS = 3L
        const val MAX_TITLE = 200
        const val MAX_DESC = 400
        const val MAGIC = 0x52425047 // "RBPG"
        const val VERSION = 1
        const val INVALID = Long.MIN_VALUE

        /**
         * Parses XMLTV times like "20241201183000 +0100" (offset optional, then the device time zone
         * is assumed) without SimpleDateFormat, which is far too slow for 500k programmes.
         */
        fun parseXmltvTime(s: String?, tz: TimeZone): Long {
            if (s == null) return INVALID
            val t = s.trim()
            if (t.length < 12) return INVALID
            fun num(from: Int, len: Int): Int {
                var v = 0
                for (i in from until from + len) {
                    val d = t[i] - '0'
                    if (d !in 0..9) return -1
                    v = v * 10 + d
                }
                return v
            }
            val year = num(0, 4)
            val month = num(4, 2)
            val day = num(6, 2)
            val hour = num(8, 2)
            val minute = num(10, 2)
            if (year < 0 || month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59) return INVALID
            var i = 12
            var second = 0
            if (t.length >= 14) {
                val sec = num(12, 2)
                if (sec >= 0) { second = sec.coerceAtMost(59); i = 14 }
            }
            val local = ((daysFromCivil(year, month, day) * 24 + hour) * 60 + minute) * 60_000L + second * 1000L

            while (i < t.length && t[i] == ' ') i++
            if (i < t.length && (t[i] == '+' || t[i] == '-')) {
                val sign = if (t[i] == '+') 1 else -1
                val digits = t.substring(i + 1).replace(":", "")
                if (digits.length >= 4) {
                    val hh = digits.substring(0, 2).toIntOrNull()
                    val mm = digits.substring(2, 4).toIntOrNull()
                    if (hh != null && mm != null) return local - sign * (hh * 3600_000L + mm * 60_000L)
                } else if (digits.length >= 2) {
                    val hh = digits.substring(0, 2).toIntOrNull()
                    if (hh != null) return local - sign * hh * 3600_000L
                }
            } else if (i < t.length && t[i] == 'Z') {
                return local
            }
            // No offset: device local time (good enough except within the DST switch hour).
            return local - tz.getOffset(local)
        }

        /** Days since 1970-01-01 for a proleptic Gregorian date (Howard Hinnant's algorithm). */
        private fun daysFromCivil(y0: Int, m: Int, d: Int): Long {
            val y = if (m <= 2) y0 - 1 else y0
            val era = (if (y >= 0) y else y - 399) / 400
            val yoe = y - era * 400
            val mp = (m + 9) % 12
            val doy = (153 * mp + 2) / 5 + d - 1
            val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
            return era * 146097L + doe - 719468
        }
    }
}
