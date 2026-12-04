package app.reelbox.tv.data.trakt

import android.util.Log
import app.reelbox.tv.Graph
import app.reelbox.tv.data.AppSettings
import app.reelbox.tv.data.Net
import app.reelbox.tv.data.long
import app.reelbox.tv.data.obj
import app.reelbox.tv.data.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Minimal Trakt API v2 client (https://trakt.docs.apiary.io). Uses the owner's own Trakt API app
 * (Client ID + Secret from Settings) and device-code OAuth tokens stored in [AppSettings].
 */
internal object TraktApi {
    private const val TAG = "Trakt"
    private const val BASE = "https://api.trakt.tv"
    /** Trakt is moving sign-in calls (/oauth/...) to auth.trakt.tv; api.trakt.tv is the fallback. */
    private const val AUTH_BASE = "https://auth.trakt.tv"
    const val REDIRECT_URI = "urn:ietf:wg:oauth:2.0:oob"
    private const val DAY_MS = 24 * 3600_000L
    private val JSON_TYPE = "application/json".toMediaType()
    private val refreshLock = Mutex()

    class Result(val code: Int, val body: JsonElement?) {
        val ok: Boolean get() = code in 200..299
    }

    private val settings: AppSettings get() = Graph.store.state.value.settings

    /** Blocking HTTP call: only from Dispatchers.IO. Sign-in calls try auth.trakt.tv first. */
    fun call(method: String, path: String, body: JsonObject? = null, token: String? = null): Result {
        if (path.startsWith("/oauth/")) {
            val viaAuth = runCatching { callAt(AUTH_BASE, method, path, body, token) }.getOrNull()
            if (viaAuth != null && viaAuth.code != 404 && viaAuth.code < 500) return viaAuth
        }
        return callAt(BASE, method, path, body, token)
    }

    /** Apps created since Oct 2026 have no Client Secret (public PKCE / device-flow clients): send it only if set. */
    fun JsonObjectBuilder.secretIfAny() {
        val secret = settings.traktClientSecret.trim()
        if (secret.isNotEmpty()) put("client_secret", secret)
    }

    private fun callAt(base: String, method: String, path: String, body: JsonObject?, token: String?): Result {
        val s = settings
        val b = Request.Builder().url(base + path)
            .header("Content-Type", "application/json")
            .header("trakt-api-version", "2")
            .header("trakt-api-key", s.traktClientId.trim())
        if (token != null) b.header("Authorization", "Bearer $token")
        if (method == "POST") b.post((body?.toString() ?: "{}").toRequestBody(JSON_TYPE))
        return Net.downloadClient.newCall(b.build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            val el = if (text.isBlank()) null else runCatching { Net.json.parseToJsonElement(text) }.getOrNull()
            Result(r.code, el)
        }
    }

    /** Signed-in call; refreshes the token when it's about to expire or Trakt says 401. Never throws. */
    suspend fun authed(method: String, path: String, body: JsonObject? = null): Result = withContext(Dispatchers.IO) {
        try {
            val token = freshToken() ?: return@withContext Result(401, null)
            val r = call(method, path, body, token)
            if (r.code != 401) return@withContext r
            val again = refresh(usedToken = token) ?: return@withContext r
            call(method, path, body, again)
        } catch (e: Exception) {
            Log.w(TAG, "$method $path failed: ${e.message}")
            Result(-1, null)
        }
    }

    private suspend fun freshToken(): String? {
        val s = settings
        if (s.traktAccessToken.isBlank()) return null
        if (s.traktExpiresAt == 0L || s.traktExpiresAt - System.currentTimeMillis() > DAY_MS) return s.traktAccessToken
        // Less than a day left (tokens last 7 days): refresh, but keep using the old one if that fails and it's still valid.
        return refresh(usedToken = s.traktAccessToken)
            ?: settings.traktAccessToken.takeIf { it.isNotBlank() && settings.traktExpiresAt > System.currentTimeMillis() }
    }

    /** New access token from the refresh token. Null when not possible. On IO. */
    private suspend fun refresh(usedToken: String): String? = refreshLock.withLock {
        val s = settings
        // Another call refreshed while this one waited for the lock.
        if (s.traktAccessToken.isNotBlank() && s.traktAccessToken != usedToken) return@withLock s.traktAccessToken
        if (s.traktRefreshToken.isBlank() || s.traktClientId.isBlank()) return@withLock null
        // Secret-less apps may want no redirect_uri or a loopback one; try the variants before giving up.
        var r: Result? = null
        for (redirect in listOf(REDIRECT_URI, null, "http://localhost")) {
            r = runCatching {
                call(
                    "POST", "/oauth/token",
                    buildJsonObject {
                        put("refresh_token", s.traktRefreshToken)
                        put("client_id", s.traktClientId.trim())
                        secretIfAny()
                        if (redirect != null) put("redirect_uri", redirect)
                        put("grant_type", "refresh_token")
                    },
                )
            }.getOrNull() ?: return@withLock null
            if (r.code != 400) break
        }
        if (r == null) return@withLock null
        val o = r.body.obj()
        if (r.code == 200 && o != null && saveTokens(o)) return@withLock settings.traktAccessToken
        if (r.code == 400 || r.code == 401) {
            // Refresh token revoked or expired: the owner has to connect again.
            Log.w(TAG, "token refresh refused (${r.code}); signing out of Trakt")
            Graph.store.updateSettings { it.copy(traktAccessToken = "", traktRefreshToken = "", traktExpiresAt = 0) }
            TraktSync.note("Trakt sign-in expired. Press Connect to sign in again.")
        }
        null
    }

    /** Stores tokens from /oauth/device/token or /oauth/token. */
    fun saveTokens(o: JsonObject): Boolean {
        val access = o.str("access_token") ?: return false
        val refreshToken = o.str("refresh_token").orEmpty()
        val expiresIn = o.long("expires_in") ?: (7 * 24 * 3600L)
        val created = o.long("created_at") ?: (System.currentTimeMillis() / 1000)
        Graph.store.updateSettings {
            it.copy(traktAccessToken = access, traktRefreshToken = refreshToken, traktExpiresAt = (created + expiresIn) * 1000)
        }
        return true
    }

    /** Best effort: tells Trakt to forget the token. On IO. */
    fun revoke(token: String) {
        val s = settings
        runCatching {
            call(
                "POST", "/oauth/revoke",
                buildJsonObject {
                    put("token", token)
                    put("client_id", s.traktClientId.trim())
                    secretIfAny()
                },
            )
        }
    }
}
