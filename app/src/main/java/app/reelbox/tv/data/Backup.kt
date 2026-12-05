package app.reelbox.tv.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * Copy of the whole app state (playlists, logins, profiles, favourites, settings) in shared storage,
 * so you can uninstall and reinstall GoldTv (to refresh the TV home-screen icon) without setting everything up again.
 * The file is only ever on the TV, never uploaded anywhere. It contains your playlist login, so don't share it.
 * Android 10+ (Fire OS 8) only lets a reinstalled app see other files if they are media, so the copy is stored
 * as a (fake) audio file in Music/GoldTv: it is just JSON text. Older Fire OS writes a plain file in Downloads.
 */
object Backup {
    const val NAME = "GoldTv-backup.mp3"

    private fun file() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "GoldTv-backup.json")

    /** Returns null on success, or a plain-language reason. */
    fun write(ctx: Context, json: String): String? {
        var error: String? = null
        if (Build.VERSION.SDK_INT >= 29) {
            error = runCatching { writeMediaStore(ctx, json); null }.getOrElse { "Could not save to Downloads (${it.javaClass.simpleName})" }
        }
        if (Build.VERSION.SDK_INT < 29 || error != null) {
            val direct = runCatching { file().apply { parentFile?.mkdirs() }.writeText(json); null }.getOrElse { it.javaClass.simpleName }
            if (direct == null) return null
            if (error == null) error = "Could not save to Downloads ($direct)"
        }
        return error
    }

    fun read(ctx: Context): String? {
        if (Build.VERSION.SDK_INT >= 29) runCatching { readMediaStore(ctx) }.getOrNull()?.let { return it }
        return runCatching { file().takeIf { it.exists() }?.readText() }.getOrNull()
    }

    fun exists(ctx: Context): Boolean = read(ctx) != null

    private fun writeMediaStore(ctx: Context, json: String) {
        val r = ctx.contentResolver
        val coll = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        // Reuse our own earlier copy when we can; otherwise add a fresh one (read() picks the newest).
        val existing = r.query(coll, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(NAME), null)?.use {
            if (it.moveToFirst()) android.content.ContentUris.withAppendedId(coll, it.getLong(0)) else null
        }
        val uri = existing?.takeIf { u -> runCatching { r.openOutputStream(u, "wt")?.use { o -> o.write(json.toByteArray()) }; true }.getOrDefault(false) }
        if (uri != null) return
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, NAME)
            put(MediaStore.MediaColumns.MIME_TYPE, "audio/mpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/GoldTv")
        }
        val fresh = r.insert(coll, values) ?: error("insert failed")
        r.openOutputStream(fresh, "wt")!!.use { it.write(json.toByteArray()) }
    }

    private fun readMediaStore(ctx: Context): String? {
        val r = ctx.contentResolver
        val coll = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        r.query(
            coll, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("GoldTv-backup%"),
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                val u = android.content.ContentUris.withAppendedId(coll, c.getLong(0))
                val text = runCatching { r.openInputStream(u)?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
                if (!text.isNullOrBlank()) return text
            }
        }
        return null
    }
}
