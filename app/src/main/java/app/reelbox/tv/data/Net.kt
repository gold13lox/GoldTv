package app.reelbox.tv.data

import app.reelbox.tv.Graph
import app.reelbox.tv.net.NetworkHooks
import app.reelbox.tv.net.VpnFriendlyDns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Shared HTTP clients and JSON config.
 *
 * Tuned for VPNs (NordVPN etc.) and flaky IPTV providers:
 *  - Short connect timeout so a dead server fails fast instead of hanging for 15s+.
 *  - [client] (player + small calls) has a moderate read timeout so a stalled stream errors out
 *    and the player can reconnect; [downloadClient] allows slow reads for big playlists/EPG.
 *  - Both share one connection pool, which is flushed whenever the network or VPN changes
 *    (see [app.reelbox.tv.net.NetworkHooks]): sockets opened through the old VPN server are
 *    dead after a switch and would otherwise hang until a timeout.
 *  - DNS retries once and prefers IPv4 (see [app.reelbox.tv.net.VpnFriendlyDns]).
 *  - HTTP/2 stays enabled (TLS hosts like TMDB benefit), with a ping so a dead HTTP/2
 *    connection is noticed quickly. Most IPTV panels are plain http and use HTTP/1.1 anyway.
 */
object Net {
    const val DEFAULT_USER_AGENT = "Reelbox/0.1 (Linux; Android TV)"

    /** The custom User-Agent from Settings if set, else [DEFAULT_USER_AGENT]. */
    val USER_AGENT: String
        get() = runCatching { Graph.store.state.value.settings.userAgent.trim() }
            .getOrNull()?.takeIf { it.isNotEmpty() } ?: DEFAULT_USER_AGENT

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
        encodeDefaults = true
    }

    /** One pool for both clients so a network change can flush every idle socket at once. */
    val connectionPool = ConnectionPool(8, 2, TimeUnit.MINUTES)

    /** Fills in the User-Agent on requests that don't set one (instead of OkHttp's "okhttp/x.y"). */
    private val userAgentInterceptor = object : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val req = chain.request()
            return chain.proceed(
                if (req.header("User-Agent") == null) req.newBuilder().header("User-Agent", USER_AGENT).build() else req,
            )
        }
    }

    /** Player streams and small API calls. */
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .connectionPool(connectionPool)
        .dispatcher(Dispatcher().apply { maxRequests = 64; maxRequestsPerHost = 16 }) // multi-view + segments
        .dns(VpnFriendlyDns)
        .addInterceptor(userAgentInterceptor)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * Big downloads (playlists, Xtream catalog JSON, XMLTV, recordings): same pool, DNS and
     * dispatcher, but tolerates panels that take a long time to send the first byte.
     */
    val downloadClient: OkHttpClient = client.newBuilder()
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    init {
        NetworkHooks.install()
    }

    /** Close idle sockets (they may belong to a VPN tunnel/server that no longer exists). */
    fun evictConnections() {
        runCatching { connectionPool.evictAll() }
    }

    fun request(url: String, headers: Map<String, String> = emptyMap()): Request =
        Request.Builder().url(url).header("User-Agent", USER_AGENT)
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()

    /** Blocking open; caller must close the response. */
    fun open(url: String, headers: Map<String, String> = emptyMap()): Response {
        val r = downloadClient.newCall(request(url, headers)).execute()
        if (!r.isSuccessful) {
            val code = r.code
            r.close()
            throw IOException("HTTP $code from ${redact(url)}")
        }
        return r
    }

    suspend fun getString(url: String, headers: Map<String, String> = emptyMap()): String =
        withContext(Dispatchers.IO) { open(url, headers).use { it.body?.string() ?: "" } }

    suspend fun getJson(url: String, headers: Map<String, String> = emptyMap()): JsonElement =
        json.parseToJsonElement(getString(url, headers))

    /** Never show credentials in error messages. */
    fun redact(url: String): String = url.substringBefore('?')

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}

// ---- Lenient JSON helpers: IPTV panels mix numbers, strings, "" and null freely. ----

fun JsonElement?.obj(): JsonObject? = this as? JsonObject
fun JsonElement?.arr(): JsonArray? = this as? JsonArray

fun JsonObject.str(k: String): String? =
    (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

fun JsonObject.int(k: String): Int? = str(k)?.toDoubleOrNull()?.toInt()
fun JsonObject.long(k: String): Long? = str(k)?.toDoubleOrNull()?.toLong()
fun JsonObject.dbl(k: String): Double? = str(k)?.replace(',', '.')?.toDoubleOrNull()
