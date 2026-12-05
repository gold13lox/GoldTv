package app.reelbox.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Minimal Xtream Codes "player_api" client. Every call does its download *and* JSON parsing on
 * Dispatchers.IO, so it is safe to call from the main thread (e.g. a Compose produceState).
 */
class XtreamClient(private val cfg: SourceConfig) {

    val base: String = normalizeBase(cfg.url)
    private val u = Net.enc(cfg.username)
    private val p = Net.enc(cfg.password)

    private fun api(action: String? = null, extra: String = "") =
        "$base/player_api.php?username=$u&password=$p" + (action?.let { "&action=$it" } ?: "") + extra

    private suspend fun getJson(url: String): JsonElement = withContext(Dispatchers.IO) { Net.getJson(url) }

    suspend fun authenticate(): JsonObject {
        val root = getJson(api()).obj() ?: throw IOException("Server did not answer like an Xtream panel")
        val info = root["user_info"].obj() ?: throw IOException("Server did not return account info")
        if (info.int("auth") != 1) throw IOException("Login rejected: check username and password")
        val status = info.str("status")
        if (status != null && !status.equals("Active", ignoreCase = true)) throw IOException("Account status: $status")
        return root
    }

    suspend fun categories(type: String): Map<String, String> =
        (getJson(api("get_${type}_categories")).arr() ?: JsonArray(emptyList()))
            .mapNotNull { it.obj() }
            .associate { (it.str("category_id") ?: "") to (it.str("category_name") ?: "") }

    /** Whole list in memory. Prefer [forEachItem] for the big stream lists. */
    suspend fun list(action: String): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        forEachItem(action) { out += it }
        return out
    }

    /**
     * Streams a big list (get_live_streams, get_vod_streams, get_series) item by item straight from
     * the HTTP response, so only one item is decoded at a time. [lowPriority] runs the parse at
     * background thread priority (used for silent refreshes while something is playing).
     */
    suspend fun forEachItem(action: String, lowPriority: Boolean = false, onItem: (JsonObject) -> Unit): Int =
        withContext(Dispatchers.IO) {
            DiskIo.lowPriority(lowPriority) {
                Net.open(api(action)).use { resp ->
                    val body = resp.body ?: return@use 0
                    JsonStreams.forEachObject(body.byteStream()) { o ->
                        ensureActive()
                        onItem(o)
                    }
                }
            }
        }

    /** The first few characters the provider answers for [action]; for telling the owner why a list came back empty. */
    suspend fun peek(action: String): String = withContext(Dispatchers.IO) {
        runCatching {
            Net.open(api(action)).use { resp ->
                val buf = ByteArray(160)
                val n = resp.body?.byteStream()?.read(buf) ?: -1
                if (n <= 0) "an empty answer" else "\"" + String(buf, 0, n, Charsets.UTF_8).replace(u, "***").replace(p, "***").replace('\n', ' ').trim() + "\""
            }
        }.getOrElse { "an error (${it.message?.take(80) ?: it.javaClass.simpleName})" }
    }

    suspend fun seriesInfo(seriesId: Int): JsonObject =
        getJson(api("get_series_info", "&series_id=$seriesId")).obj() ?: JsonObject(emptyMap())

    suspend fun vodInfo(vodId: Int): JsonObject =
        getJson(api("get_vod_info", "&vod_id=$vodId")).obj() ?: JsonObject(emptyMap())

    fun liveUrl(id: Int, ext: String) = "$base/live/$u/$p/$id.$ext"
    fun movieUrl(id: Int, ext: String?) = "$base/movie/$u/$p/$id.${ext ?: "mp4"}"
    fun episodeUrl(id: String, ext: String?) = "$base/series/$u/$p/$id.${ext ?: "mp4"}"
    fun xmltvUrl() = "$base/xmltv.php?username=$u&password=$p"

    /** Catch-up / archive URL. Most panels expect the start time in the server's local time;
     *  device time zone is the usual match. */
    fun catchupUrl(streamId: Int, startMs: Long, durationMin: Int): String {
        val start = SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.US).format(Date(startMs))
        return "$base/timeshift/$u/$p/$durationMin/$start/$streamId.ts"
    }

    /** Episodes from get_series_info. Panels return "episodes" as either {"1":[...]} or [[...]]. */
    fun parseEpisodes(info: JsonObject): List<Episode> {
        val out = ArrayList<Episode>()
        fun take(el: JsonElement?) {
            el.arr()?.forEach { e ->
                val o = e.obj() ?: return@forEach
                val id = o.str("id") ?: return@forEach
                val ext = o.str("container_extension")
                val i = o["info"].obj()
                val title = o.str("title") ?: "Episode"
                out += Episode(
                    id = id,
                    season = o.int("season") ?: 1,
                    number = o.int("episode_num") ?: (out.size + 1),
                    title = Normalizer.parse(title).title.ifBlank { title },
                    plot = i?.str("plot"),
                    still = i?.str("movie_image"),
                    durationSecs = i?.int("duration_secs"),
                    rating = i?.dbl("rating")?.takeIf { it > 0 },
                    variants = listOf(StreamVariant(episodeUrl(id, ext), Quality.UNKNOWN, title)),
                )
            }
        }
        when (val eps = info["episodes"]) {
            is JsonObject -> eps.values.forEach { take(it) }
            is JsonArray -> eps.forEach { take(it) }
            else -> Unit
        }
        return out
    }

    companion object {
        fun normalizeBase(url: String): String {
            var s = url.trim()
            if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
            s = s.substringBefore("/player_api.php").substringBefore("/get.php").substringBefore("/xmltv.php")
            return s.trimEnd('/')
        }

        /** Recognise "http://host:port/get.php?username=..&password=.." pasted as an M3U link. */
        fun fromGetPhp(url: String): SourceConfig? {
            if (!url.contains("get.php") || !url.contains("username=")) return null
            val q = url.substringAfter('?').split('&').associate {
                it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
            }
            val user = q["username"] ?: return null
            val pass = q["password"] ?: return null
            return SourceConfig(SourceType.XTREAM, "My playlist", normalizeBase(url), user, pass)
        }
    }
}
