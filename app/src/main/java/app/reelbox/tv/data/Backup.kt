package app.reelbox.tv.data

import android.os.Environment
import java.io.File

/**
 * Copy of the whole app state (playlists, logins, profiles, favourites, settings) in the public Downloads folder,
 * so you can uninstall and reinstall GoldTv (to refresh the TV home-screen icon) without setting everything up again.
 * The file is only ever on the TV, never uploaded anywhere. It contains your playlist login, so don't share it.
 */
object Backup {
    const val NAME = "GoldTv-backup.json"

    fun file() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), NAME)

    fun exists(): Boolean = runCatching { file().exists() }.getOrDefault(false)

    /** Returns null on success, or a plain-language reason. */
    fun write(json: String): String? = runCatching {
        val f = file()
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        tmp.writeText(json)
        if (f.exists()) f.delete()
        if (!tmp.renameTo(f)) { f.writeText(json); tmp.delete() }
        null
    }.getOrElse { "This TV does not let GoldTv save to Downloads (${it.javaClass.simpleName})" }

    fun read(): String? = runCatching { file().takeIf { it.exists() }?.readText() }.getOrNull()
}
