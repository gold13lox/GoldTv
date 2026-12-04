package app.reelbox.tv.data

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves a crash report on the device when GoldTv crashes (what failed, where, app + Fire OS version),
 * keeps the last few, and tells the owner on the next start. Reports never leave the device on their own:
 * the owner can read/copy them from Settings → Crash reports or the Phone remote's "Report" tab.
 */
object CrashReports {
    private const val KEEP = 5
    private lateinit var dir: File
    private var versionLine = ""

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        dir = File(app.filesDir, "crashes").apply { mkdirs() }
        versionLine = runCatching {
            val i = app.packageManager.getPackageInfo(app.packageName, 0)
            "GoldTv ${i.versionName} (${PackageInfoCompat.getLongVersionCode(i)})"
        }.getOrDefault("GoldTv")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { write(thread, error) }
            previous?.uncaughtException(thread, error)
        }
        // Tell the owner once, on the next launch.
        val flag = File(dir, ".unseen")
        if (flag.exists()) {
            flag.delete()
            Handler(Looper.getMainLooper()).postDelayed({
                Toast.makeText(app, "GoldTv closed unexpectedly last time. A crash report was saved (Settings → Crash reports).", Toast.LENGTH_LONG).show()
            }, 4_000)
        }
    }

    private fun write(thread: Thread, error: Throwable) {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        val now = Date()
        val text = buildString {
            appendLine("GoldTv crash report")
            appendLine("When: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(now)}")
            appendLine("App: $versionLine")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            appendLine("Thread: ${thread.name}")
            appendLine()
            append(sw.toString().take(30_000))
        }
        File(dir, "crash-${now.time}.txt").writeText(text)
        File(dir, ".unseen").writeText("1")
        list().drop(KEEP).forEach { it.delete() }
    }

    /** Newest first. */
    fun list(): List<File> =
        if (!::dir.isInitialized) emptyList()
        else dir.listFiles { f -> f.name.startsWith("crash-") }?.sortedByDescending { it.lastModified() }.orEmpty()

    fun latestText(): String? = list().firstOrNull()?.let { runCatching { it.readText() }.getOrNull() }

    fun clear() { list().forEach { it.delete() } }
}
