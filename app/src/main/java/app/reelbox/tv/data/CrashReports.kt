package app.reelbox.tv.data

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.content.pm.PackageInfoCompat
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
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
        File(dir, "crash-${now.time}.txt").writeText(redact(text))
        File(dir, ".unseen").writeText("1")
        list().drop(KEEP).forEach { it.delete() }
    }

    /**
     * Crash reports can end up on the public GitHub repo, so strip anything private first: playlist
     * logins, server addresses, API keys and tokens.
     */
    fun redact(text: String): String {
        var t = text
        runCatching {
            val st = app.reelbox.tv.Graph.store.state.value
            val secrets = buildList {
                st.sources.forEach { add(it.username); add(it.password); add(it.url); add(it.epgUrl) }
                st.settings.let { s ->
                    add(s.tmdbKey); add(s.omdbKey); add(s.traktClientId); add(s.traktClientSecret)
                    add(s.traktAccessToken); add(s.traktRefreshToken); add(s.githubCrashToken)
                }
            }.filter { it.length >= 3 }.sortedByDescending { it.length }
            for (s in secrets) t = t.replace(s, "***")
        }
        t = t.replace(Regex("""(?i)(username|password|api_key|apikey|token|key|pass)=[^&\s"']+"""), "$1=***")
        t = t.replace(Regex("""/(live|movie|series|timeshift)/[^/\s]+/[^/\s]+/"""), "/$1/***/***/")
        t = t.replace(Regex("""(?i)\bhttps?://(?!api\.themoviedb|image\.tmdb|www\.omdbapi|api\.trakt|github\.com|api\.github)[^\s/"'<>]+"""), "http://<server>")
        return t
    }

    /** Post unsent reports to GitHub issues when the owner has set a token (Settings → Crash reports). */
    fun uploadPending() {
        val token = runCatching { app.reelbox.tv.Graph.store.state.value.settings.githubCrashToken.trim() }.getOrDefault("")
        if (token.isEmpty()) return
        Thread {
            for (f in list().filter { !File(dir, it.name + ".sent").exists() }.take(3)) {
                runCatching {
                    val text = redact(f.readText())
                    val first = text.lines().firstOrNull { it.contains("Exception") || it.contains("Error") }?.trim()?.take(90) ?: "crash"
                    val body = kotlinx.serialization.json.buildJsonObject {
                        put("title", kotlinx.serialization.json.JsonPrimitive("Crash: $first"))
                        put("body", kotlinx.serialization.json.JsonPrimitive("Sent automatically by GoldTv.\n\n```text\n${text.take(60_000)}\n```"))
                    }.toString()
                    val req = okhttp3.Request.Builder()
                        .url("https://api.github.com/repos/gold13lox/GoldTv/issues")
                        .header("Authorization", "Bearer $token")
                        .header("Accept", "application/vnd.github+json")
                        .post(body.toRequestBody("application/json".toMediaTypeOrNull()))
                        .build()
                    Net.client.newCall(req).execute().use { r ->
                        if (r.code == 201) File(dir, f.name + ".sent").writeText("1")
                        else android.util.Log.w("CrashReports", "GitHub upload failed: ${r.code}")
                    }
                }
            }
        }.apply { isDaemon = true }.start()
    }

    /** Newest first. */
    fun list(): List<File> =
        if (!::dir.isInitialized) emptyList()
        else dir.listFiles { f -> f.name.startsWith("crash-") && f.name.endsWith(".txt") }?.sortedByDescending { it.lastModified() }.orEmpty()

    fun latestText(): String? = list().firstOrNull()?.let { runCatching { it.readText() }.getOrNull() }

    fun clear() { dir.listFiles { f -> f.name.startsWith("crash-") }?.forEach { it.delete() } }
}
