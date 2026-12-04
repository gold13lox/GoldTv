package app.reelbox.tv.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * In-app updates from this repo's "latest" GitHub release, so the owner never needs Downloader again.
 * The new APK is streamed straight into Android's installer (no file is left behind), and because
 * every build is signed with the same key it installs over the old one with all settings kept.
 */
object Updater {
    private const val TAG = "Updater"
    private const val RELEASE = "https://github.com/gold13lox/GoldTv/releases/download/latest/"
    private const val ACTION = "app.goldtv.tv.UPDATE_STATUS"

    data class Ui(
        val installedName: String = "",
        val installedCode: Long = 0,
        val latestName: String? = null,
        val latestCode: Long? = null,
        val message: String? = null,
        val busy: Boolean = false,
        /** 0..1 while downloading. */
        val progress: Float? = null,
    ) {
        val updateAvailable: Boolean get() = (latestCode ?: 0) > installedCode
    }

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var app: Context
    private var job: Job? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    // Android shows its "Install / Update?" confirmation.
                    val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { context.startActivity(confirm) }
                            .onFailure { note("Couldn't open the installer: ${it.message}") }
                    }
                }
                PackageInstaller.STATUS_SUCCESS -> note("Updated. Restarting…")
                else -> {
                    val why = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                    Log.w(TAG, "install failed: $status $why")
                    note("The update didn't install${why?.let { ": $it" } ?: "."}")
                }
            }
        }
    }

    fun start(ctx: Context) {
        app = ctx.applicationContext
        runCatching {
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            _ui.value = _ui.value.copy(installedName = info.versionName ?: "", installedCode = PackageInfoCompat.getLongVersionCode(info))
        }
        runCatching { ContextCompat.registerReceiver(app, receiver, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED) }
        // Quietly look for a new version shortly after launch.
        scope.launch {
            delay(20_000)
            check(silent = true)
        }
    }

    private fun note(msg: String) { _ui.value = _ui.value.copy(message = msg, busy = false, progress = null) }

    fun checkNow() { scope.launch { check(silent = false) } }

    private suspend fun check(silent: Boolean) {
        if (!silent) _ui.value = _ui.value.copy(message = "Checking for updates…", busy = true)
        val text = runCatching {
            Net.downloadClient.newCall(Request.Builder().url(RELEASE + "version.txt").build()).execute().use { r ->
                if (r.isSuccessful) r.body?.string() else null
            }
        }.getOrNull()
        val lines = text?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val code = lines.getOrNull(0)?.toLongOrNull()
        if (code == null) {
            if (!silent) note("Couldn't check for updates. Check the internet connection.")
            return
        }
        val name = lines.getOrNull(1) ?: code.toString()
        val cur = _ui.value
        _ui.value = cur.copy(latestCode = code, latestName = name, busy = false, message = if (silent) cur.message else null)
        if (code > cur.installedCode) {
            if (silent) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(app, "GoldTv $name is available: Settings → App updates", Toast.LENGTH_LONG).show()
                }
            } else note("GoldTv $name is available.")
        } else if (!silent) note("You're on the newest version.")
    }

    /** True when GoldTv may install APKs (Android 8+ asks per app). */
    private fun allowedToInstall(): Boolean =
        Build.VERSION.SDK_INT < 26 || app.packageManager.canRequestPackageInstalls()

    fun install() {
        if (job?.isActive == true) return
        if (!allowedToInstall()) {
            val opened = runCatching {
                app.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.isSuccess
            note(
                if (opened) "Turn on \"Allow from this source\" for GoldTv, then press Install again."
                else "Allow GoldTv to install apps: Settings → My Fire TV → Developer Options → Install unknown apps → GoldTv → On. Then press Install again.",
            )
            return
        }
        job = scope.launch {
            _ui.value = _ui.value.copy(message = "Downloading update…", busy = true, progress = 0f)
            try {
                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(app.packageName)
                Net.downloadClient.newCall(Request.Builder().url(RELEASE + "GoldTv.apk").build()).execute().use { r ->
                    val body = r.body
                    if (!r.isSuccessful || body == null) {
                        note("Download failed (HTTP ${r.code}). Try again in a minute.")
                        return@launch
                    }
                    val total = body.contentLength()
                    val sessionId = installer.createSession(params)
                    installer.openSession(sessionId).use { session ->
                        session.openWrite("GoldTv.apk", 0, if (total > 0) total else -1).use { out ->
                            body.byteStream().use { input ->
                                val buf = ByteArray(64 * 1024)
                                var done = 0L
                                var lastShown = 0f
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    done += n
                                    if (total > 0) {
                                        val p = done.toFloat() / total
                                        if (p - lastShown >= 0.02f) {
                                            lastShown = p
                                            _ui.value = _ui.value.copy(progress = p)
                                        }
                                    }
                                }
                            }
                            session.fsync(out)
                        }
                        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                        val pending = PendingIntent.getBroadcast(app, sessionId, Intent(ACTION).setPackage(app.packageName), flags)
                        _ui.value = _ui.value.copy(message = "Installing…", progress = null)
                        session.commit(pending.intentSender)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "update failed", e)
                note("The update failed: ${e.message ?: "unknown error"}")
            }
        }
    }
}
