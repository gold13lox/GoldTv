package app.reelbox.tv.data

import android.content.Context
import android.util.Base64
import app.reelbox.tv.Graph
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException

/**
 * What "Copy setup to another TV" sends: the whole app state (playlists, keys, profiles, favourites,
 * history, settings) plus profile photos. Encrypted by [SetupTransfer] before it leaves the TV.
 */
object TransferPayload {
    private val safeName = Regex("""^[A-Za-z0-9_.-]{1,80}$""")

    /** Sending TV, any background thread. */
    fun build(ctx: Context): ByteArray {
        val st = Graph.store.state.value
        val clean = st.copy(
            // Recordings point at files on this TV only.
            recordings = emptyList(),
            // Trakt refresh tokens are single-use: two TVs sharing one would sign each other out.
            // The new TV keeps the Trakt app keys and just presses Connect once.
            settings = st.settings.copy(traktAccessToken = "", traktRefreshToken = "", traktExpiresAt = 0, traktUser = ""),
        )
        val avatars = buildJsonObject {
            for (p in st.profiles) {
                val f = Avatars.file(ctx, p.avatar) ?: continue
                val bytes = runCatching { f.readBytes() }.getOrNull() ?: continue
                put(f.name, Base64.encodeToString(bytes, Base64.NO_WRAP))
            }
        }
        val root = buildJsonObject {
            put("v", 1)
            put("state", Net.json.encodeToJsonElement(AppState.serializer(), clean))
            put("avatars", avatars)
        }
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * Receiving TV, background thread: replaces this TV's playlists, profiles, favourites, history and
     * settings with the ones received, and writes the profile photos. Keeps this TV's own Trakt sign-in,
     * recordings and one-time look migrations. Throws [IOException] with a readable message on bad data.
     */
    fun apply(ctx: Context, bytes: ByteArray) {
        val root = runCatching { Net.json.parseToJsonElement(String(bytes, Charsets.UTF_8)) }.getOrNull().obj()
            ?: throw IOException("The other TV sent something GoldTv can't read")
        val stateEl = root["state"] ?: throw IOException("The other TV sent something GoldTv can't read")
        val incoming = runCatching { Net.json.decodeFromJsonElement(AppState.serializer(), stateEl) }.getOrNull()
            ?: throw IOException("The other TV sent something GoldTv can't read")
        if (incoming.sources.isEmpty()) throw IOException("The other TV has no playlist yet")

        // Profile photos first, so the profiles never point at a missing file.
        val dir = Avatars.dir(ctx)
        val written = HashSet<String>()
        (root["avatars"] as? JsonObject)?.forEach { (name, value) ->
            if (!safeName.matches(name) || name.startsWith(".")) return@forEach
            val b64 = (value as? JsonPrimitive)?.contentOrNull ?: return@forEach
            val data = runCatching { Base64.decode(b64, Base64.NO_WRAP) }.getOrNull() ?: return@forEach
            if (runCatching { File(dir, name).writeBytes(data) }.isSuccess) written += name
        }
        val profiles = incoming.profiles.map { p -> if (p.avatar != null && p.avatar !in written) p.copy(avatar = null) else p }

        Graph.store.update { mine ->
            incoming.copy(
                profiles = profiles,
                activeSource = incoming.activeSource.coerceIn(0, incoming.sources.size - 1),
                lastProfileId = incoming.lastProfileId?.takeIf { id -> profiles.any { it.id == id } },
                recordings = mine.recordings,
                settings = incoming.settings.copy(
                    traktAccessToken = mine.settings.traktAccessToken,
                    traktRefreshToken = mine.settings.traktRefreshToken,
                    traktExpiresAt = mine.settings.traktExpiresAt,
                    traktUser = mine.settings.traktUser,
                    designVersion = maxOf(mine.settings.designVersion, incoming.settings.designVersion),
                ),
            )
        }
        Graph.store.saveNow()

        // Old photos of this TV's previous profiles are no longer used.
        val used = profiles.mapNotNull { it.avatar }.toSet()
        dir.listFiles()?.forEach { f -> if (f.isFile && f.name !in used) f.delete() }
    }
}
