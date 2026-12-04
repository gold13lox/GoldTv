package app.reelbox.tv.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.reelbox.tv.Graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Schedules, starts and cancels live-TV recordings. Files are MPEG-TS in the app's Movies folder. */
object Recorder {

    fun dir(ctx: Context): File =
        File(ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: ctx.filesDir, "recordings").apply { mkdirs() }

    fun schedule(ctx: Context, channel: CatalogItem, title: String, startAt: Long, endAt: Long): Recording {
        val id = UUID.randomUUID().toString().take(8)
        val safe = title.replace(Regex("[^A-Za-z0-9 ._-]"), "").take(60).ifBlank { "recording" }
        val rec = Recording(
            id = id, title = title, channelKey = channel.key, url = channel.variants.first().url,
            startAt = startAt, endAt = endAt, file = File(dir(ctx), "$safe-$id.ts").absolutePath,
        )
        Graph.store.update { it.copy(recordings = it.recordings + rec) }
        if (startAt <= System.currentTimeMillis() + 5_000) start(ctx, id) else alarm(ctx, rec)
        return rec
    }

    fun recordNow(ctx: Context, channel: CatalogItem, minutes: Int, title: String? = null): Recording {
        val now = System.currentTimeMillis()
        return schedule(ctx, channel, title ?: "${channel.title} ${java.text.DateFormat.getDateTimeInstance().format(now)}", now, now + minutes * 60_000L)
    }

    private fun alarm(ctx: Context, rec: Recording) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        // Inexact alarms need no special permission; start 2 min early to cover drift.
        val at = rec.startAt - 120_000
        if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(ctx, rec.id))
        else am.set(AlarmManager.RTC_WAKEUP, at, pending(ctx, rec.id))
    }

    private fun pending(ctx: Context, id: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, id.hashCode(),
        Intent(ctx, RecordingAlarmReceiver::class.java).putExtra("id", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun start(ctx: Context, id: String) {
        // Android 12+ can refuse to start a foreground service from the background (e.g. from an
        // inexact alarm). Record the failure instead of crashing.
        runCatching {
            ContextCompat.startForegroundService(ctx, Intent(ctx, RecordingService::class.java).setAction("start").putExtra("id", id))
        }.onFailure { setStatus(id, RecStatus.FAILED, "Android blocked the background start; open Reelbox before the show") }
    }

    fun cancel(ctx: Context, id: String) {
        (ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager)?.cancel(pending(ctx, id))
        ctx.startService(Intent(ctx, RecordingService::class.java).setAction("stop").putExtra("id", id))
        setStatus(id, RecStatus.CANCELLED)
    }

    fun delete(ctx: Context, id: String) {
        val rec = Graph.store.state.value.recordings.find { it.id == id } ?: return
        if (rec.status == RecStatus.RECORDING || rec.status == RecStatus.SCHEDULED) cancel(ctx, id)
        File(rec.file).delete()
        Graph.store.update { s -> s.copy(recordings = s.recordings.filterNot { it.id == id }) }
    }

    internal fun setStatus(id: String, status: RecStatus, error: String? = null) =
        Graph.store.update { s -> s.copy(recordings = s.recordings.map { if (it.id == id) it.copy(status = status, error = error) else it }) }
}

class RecordingAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra("id")?.let { Recorder.start(context, it) }
    }
}

class RecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        val id = intent?.getStringExtra("id")
        when (intent?.action) {
            "start" -> if (id != null) begin(id)
            "stop" -> if (id != null) jobs.remove(id)?.cancel()
        }
        if (jobs.isEmpty()) stopSelfSafely()
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val nm = NotificationManagerCompat.from(this)
        nm.createNotificationChannel(
            NotificationChannelCompat.Builder("rec", NotificationManagerCompat.IMPORTANCE_LOW).setName("Recordings").build()
        )
        val n = NotificationCompat.Builder(this, "rec")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("Reelbox is recording")
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, 42, n, type)
    }

    private fun begin(id: String) {
        if (jobs.containsKey(id)) return
        val rec = Graph.store.state.value.recordings.find { it.id == id } ?: return
        if (rec.status == RecStatus.CANCELLED) return
        jobs[id] = scope.launch {
            Recorder.setStatus(id, RecStatus.RECORDING)
            val wait = rec.startAt - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            var lastError: String? = null
            var bytes = 0L
            FileOutputStream(File(rec.file), true).use { out ->
                val buf = ByteArray(1 shl 16)
                // Reconnect until the end time: IPTV streams drop now and then.
                while (isActive && System.currentTimeMillis() < rec.endAt) {
                    try {
                        Net.open(rec.url).use { resp ->
                            val input = resp.body!!.byteStream()
                            while (isActive && System.currentTimeMillis() < rec.endAt) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                bytes += n
                            }
                        }
                    } catch (t: Throwable) {
                        lastError = t.message
                        delay(3_000)
                    }
                }
            }
            if (bytes > 0) Recorder.setStatus(id, RecStatus.DONE)
            else if (isActive) Recorder.setStatus(id, RecStatus.FAILED, lastError ?: "No data received")
            jobs.remove(id)
            if (jobs.isEmpty()) stopSelfSafely()
        }
    }

    private fun stopSelfSafely() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
