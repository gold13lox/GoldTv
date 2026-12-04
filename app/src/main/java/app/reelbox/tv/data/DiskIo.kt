package app.reelbox.tv.data

import android.os.Process
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

/** Small helpers for cache files and background work. */
internal object DiskIo {

    /**
     * Writes [target] atomically: data goes to "<target>.tmp", is flushed to disk, then renamed over
     * the old file. A crash or power cut mid-write leaves the previous cache intact.
     */
    fun writeAtomic(target: File, block: (OutputStream) -> Unit) {
        val tmp = File(target.path + ".tmp")
        try {
            FileOutputStream(tmp).use { fos ->
                val out = BufferedOutputStream(fos, 1 shl 16)
                block(out)
                out.flush()
                runCatching { fos.fd.sync() }
            }
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) throw IOException("Could not replace ${target.name}")
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    /**
     * Runs a blocking (non-suspending) chunk of work at background thread priority so a big
     * download/parse can't steal CPU from video decoding or the UI thread. Restores the priority after.
     */
    inline fun <T> lowPriority(enabled: Boolean = true, block: () -> T): T {
        if (!enabled) return block()
        val tid = Process.myTid()
        val old = runCatching { Process.getThreadPriority(tid) }.getOrDefault(Process.THREAD_PRIORITY_DEFAULT)
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
        try {
            return block()
        } finally {
            runCatching { Process.setThreadPriority(old) }
        }
    }
}

/** De-duplicates repeated strings (group names, genres, programme titles) while building big structures. */
internal class Interner(capacity: Int = 256) {
    private val map = HashMap<String, String>(capacity)
    fun of(s: String): String = map.getOrPut(s) { s }
    fun ofOrNull(s: String?): String? = s?.let { of(it) }
}

/**
 * Regex-free equivalent of [Normalizer.simplify] (lowercase, accents stripped, "&" → "and",
 * everything that isn't a-z/0-9 collapsed to single spaces). Used in hot loops (EPG name matching,
 * people search) where compiling regexes per call is too slow on a Fire TV Stick.
 */
internal object FastText {
    fun simplify(s: String): String {
        val lower = s.lowercase()
        var ascii = true
        for (c in lower) if (c.code > 127) { ascii = false; break }
        val src = if (ascii) lower else java.text.Normalizer.normalize(lower, java.text.Normalizer.Form.NFD)
        val sb = StringBuilder(src.length)
        var pendingSpace = false
        fun put(c: Char) {
            if (pendingSpace && sb.isNotEmpty()) sb.append(' ')
            pendingSpace = false
            sb.append(c)
        }
        for (c in src) {
            when {
                c in 'a'..'z' || c in '0'..'9' -> put(c)
                !ascii && Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> Unit
                c == '&' -> { pendingSpace = true; put('a'); put('n'); put('d'); pendingSpace = true }
                else -> pendingSpace = true
            }
        }
        return sb.toString()
    }
}
