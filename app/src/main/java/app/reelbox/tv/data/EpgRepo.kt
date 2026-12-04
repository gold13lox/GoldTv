package app.reelbox.tv.data

import android.content.Context
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * XMLTV guide. Programmes are stored by catalog channel key, matched by tvg-id / epg_channel_id,
 * falling back to the channel's display name.
 */
class EpgRepo(private val context: Context) {

    val guide = MutableStateFlow<Map<String, List<Programme>>>(emptyMap())
    val loading = MutableStateFlow(false)
    private val file = File(context.filesDir, "epg.json")
    private val serializer = MapSerializer(String.serializer(), ListSerializer(Programme.serializer()))

    suspend fun load(url: String, channels: List<CatalogItem>, force: Boolean = false) = withContext(Dispatchers.IO) {
        if (url.isBlank() || channels.isEmpty()) return@withContext
        if (!force && file.exists() && System.currentTimeMillis() - file.lastModified() < 6 * 3600_000L) {
            runCatching { guide.value = Net.json.decodeFromString(serializer, file.readText()) }
            if (guide.value.isNotEmpty()) return@withContext
        }
        loading.value = true
        try {
            val byId = HashMap<String, String>()
            val byName = HashMap<String, String>()
            channels.forEach { c ->
                c.epgId?.let { byId[it.lowercase()] = c.key }
                byName[Normalizer.simplify(c.title)] = c.key
            }
            val result = Net.open(url).use { resp -> parse(resp.body!!.byteStream(), byId, byName) }
            guide.value = result
            runCatching { file.writeText(Net.json.encodeToString(serializer, result)) }
        } catch (_: Throwable) {
            // Guide is optional; keep whatever we had.
        } finally {
            loading.value = false
        }
    }

    private fun parse(raw: InputStream, byId: Map<String, String>, byName: Map<String, String>): Map<String, List<Programme>> {
        val buffered = BufferedInputStream(raw, 1 shl 16)
        buffered.mark(2)
        val gz = buffered.read() == 0x1f && buffered.read() == 0x8b
        buffered.reset()
        val input: InputStream = if (gz) GZIPInputStream(buffered, 1 shl 16) else buffered

        val now = System.currentTimeMillis()
        val from = now - 2 * 86_400_000L
        val to = now + 2 * 86_400_000L
        val fmt = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
        val fmtNoZone = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
        fun time(s: String?): Long? {
            if (s.isNullOrBlank()) return null
            val t = s.trim()
            return runCatching { fmt.parse(t)!!.time }.getOrNull() ?: runCatching { fmtNoZone.parse(t.take(14))!!.time }.getOrNull()
        }

        val xmlIdToKey = HashMap<String, String>()
        val out = HashMap<String, MutableList<Programme>>()
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(input, null)

        var channelId: String? = null
        var progKey: String? = null
        var start = 0L
        var stop = 0L
        var title: String? = null
        var desc: String? = null
        var text = StringBuilder()

        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    text = StringBuilder()
                    when (p.name) {
                        "channel" -> {
                            channelId = p.getAttributeValue(null, "id")
                            channelId?.let { id -> byId[id.lowercase()]?.let { xmlIdToKey[id] = it } }
                        }
                        "programme" -> {
                            val ch = p.getAttributeValue(null, "channel")
                            progKey = ch?.let { xmlIdToKey[it] ?: byId[it.lowercase()] }
                            start = time(p.getAttributeValue(null, "start")) ?: 0
                            stop = time(p.getAttributeValue(null, "stop")) ?: 0
                            title = null; desc = null
                        }
                    }
                }
                XmlPullParser.TEXT -> text.append(p.text)
                XmlPullParser.END_TAG -> when (p.name) {
                    "display-name" -> {
                        val id = channelId
                        if (id != null && !xmlIdToKey.containsKey(id)) {
                            byName[Normalizer.simplify(text.toString())]?.let { xmlIdToKey[id] = it }
                        }
                    }
                    "channel" -> channelId = null
                    "title" -> if (title == null) title = text.toString().trim()
                    "desc" -> if (desc == null) desc = text.toString().trim().take(600)
                    "programme" -> {
                        val k = progKey
                        if (k != null && stop > from && start < to && stop > start) {
                            out.getOrPut(k) { ArrayList() } += Programme(start, stop, title ?: "", desc)
                        }
                        progKey = null
                    }
                }
            }
            ev = p.next()
        }
        return out.mapValues { (_, v) -> v.sortedBy { it.start } }
    }

    fun programmes(channelKey: String): List<Programme> = guide.value[channelKey] ?: emptyList()

    fun nowAndNext(channelKey: String, at: Long = System.currentTimeMillis()): Pair<Programme?, Programme?> {
        val list = programmes(channelKey)
        val i = list.indexOfFirst { at in it.start until it.stop }
        return if (i >= 0) list[i] to list.getOrNull(i + 1) else null to list.firstOrNull { it.start > at }
    }
}
