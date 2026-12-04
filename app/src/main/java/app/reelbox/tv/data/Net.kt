package app.reelbox.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Shared HTTP client and JSON config. */
object Net {
    const val USER_AGENT = "Reelbox/0.1 (Linux; Android TV)"

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
        encodeDefaults = true
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    fun request(url: String, headers: Map<String, String> = emptyMap()): Request =
        Request.Builder().url(url).header("User-Agent", USER_AGENT)
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()

    /** Blocking open; caller must close the response. */
    fun open(url: String, headers: Map<String, String> = emptyMap()): Response {
        val r = client.newCall(request(url, headers)).execute()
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
