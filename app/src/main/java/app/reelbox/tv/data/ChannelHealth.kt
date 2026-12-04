package app.reelbox.tv.data

import android.content.Context
import android.os.Build
import app.reelbox.tv.Graph
import app.reelbox.tv.net.NetworkMonitor
import app.reelbox.tv.net.VpnGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import okhttp3.Call
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** Consecutive playback failures [f] of one channel, the last one at [t] (epoch ms). */
@Serializable
internal data class HealthMark(val f: Int = 0, val t: Long = 0)

@Serializable
internal data class HealthFile(val marks: Map<String, HealthMark> = emptyMap())

/**
 * Passive dead-channel detection, safe for providers that allow only 1–2 connections.
 *
 * Nothing is scanned in the background: the full-screen player and the Live TV preview report how
 * a channel actually played ([recordFailure] when it could not start after every retry/source,
 * [recordSuccess] after 10 s of playback). A channel that failed once (after all its retries and
 * sources) is "dead"; 24 h after its last failure it counts as alive again so it can recover.
 * Connection-limit / forbidden answers ([REFUSED_CODES]) and having no network never count.
 * The only active check is [startCheck], run by hand for one group, one channel at a time.
 *
 * Marks are kept per playlist in a small JSON file (only failing channels are stored).
 */
class ChannelHealth(private val context: Context) {

    /** Progress of a manual "Check this group". */
    data class CheckProgress(
        val label: String,
        val done: Int,
        val total: Int,
        val offline: Int,
        val current: String? = null,
        val finished: Boolean = false,
        val note: String? = null,
    )

    private enum class Probe { OK, DEAD, REFUSED }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val saveLock = Any()
    private var playlistId: String? = null               // guarded by lock
    private var marks = HashMap<String, HealthMark>()     // guarded by lock
    private var saveJob: Job? = null                      // guarded by lock

    private val _dead = MutableStateFlow<Set<String>>(emptySet())
    /** Keys of channels currently considered offline in the active playlist. */
    val dead: StateFlow<Set<String>> = _dead.asStateFlow()

    private val checkLock = Any()
    private var checkGen = 0                              // guarded by checkLock
    private var checkJob: Job? = null                     // guarded by checkLock
    @Volatile private var probeCall: Call? = null
    private val _check = MutableStateFlow<CheckProgress?>(null)
    val check: StateFlow<CheckProgress?> = _check.asStateFlow()

    /** Short timeouts: a probe opens the stream, reads a few KB and hangs up. */
    private val probeClient: OkHttpClient by lazy {
        Net.client.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    // ---------------------------------------------------------------- passive marks

    /** Re-reads the active playlist's marks and re-applies the 24 h retry. Cheap; call when Live TV opens. */
    fun refresh() {
        scope.launch { synchronized(lock) { if (ensureLoadedLocked() != null) publishLocked() } }
    }

    /**
     * A live channel could not start after all its retries and sources. [httpCode] is the last HTTP
     * status if known: "connection limit / forbidden" answers are the account's problem, not the channel's.
     */
    fun recordFailure(key: String, httpCode: Int = 0) {
        if (offlineNow() || httpCode in REFUSED_CODES) return // not the channel's fault
        scope.launch {
            synchronized(lock) {
                if (ensureLoadedLocked() != null) {
                    val now = System.currentTimeMillis()
                    val old = marks[key]
                    val f = if (old == null || now - old.t > WINDOW_MS) 1 else old.f + 1
                    marks[key] = HealthMark(f.coerceAtMost(99), now)
                    changedLocked()
                }
            }
        }
    }

    /** A live channel played for a while: forget its failures. */
    fun recordSuccess(key: String) {
        scope.launch {
            synchronized(lock) {
                if (ensureLoadedLocked() != null && marks.remove(key) != null) changedLocked()
            }
        }
    }

    /** Settings → "Reset offline marks": every playlist starts clean. */
    fun resetAll() {
        scope.launch {
            synchronized(lock) {
                marks.clear()
                saveJob?.cancel()
                publishLocked()
            }
            synchronized(saveLock) {
                context.filesDir.listFiles()?.forEach { if (it.name.startsWith(FILE_PREFIX)) it.delete() }
            }
        }
    }

    private fun markDead(key: String) {
        synchronized(lock) {
            if (ensureLoadedLocked() == null) return
            val old = marks[key]
            val now = System.currentTimeMillis()
            val f = if (old == null || now - old.t > WINDOW_MS) 0 else old.f
            marks[key] = HealthMark(maxOf(f + 1, DEAD_AFTER), now)
            changedLocked()
        }
    }

    private fun currentId(): String? {
        val s = runCatching { Graph.store.state.value.source }.getOrNull() ?: return null
        return "${s.type}|${s.url.trim()}|${s.username}".hashCode().toUInt().toString(16)
    }

    private fun file(id: String) = File(context.filesDir, "$FILE_PREFIX$id.json")

    /** Loads the active playlist's marks if another playlist (or none) is in memory. Caller holds [lock]. */
    private fun ensureLoadedLocked(): String? {
        val id = currentId() ?: return null
        if (id == playlistId) return id
        saveJob?.cancel()
        playlistId = id
        marks = runCatching {
            val f = file(id)
            if (f.exists()) HashMap(Net.json.decodeFromString(HealthFile.serializer(), f.readText()).marks) else HashMap()
        }.getOrElse { HashMap() }
        publishLocked()
        return id
    }

    /** Drops marks older than the 3-day window and publishes the dead set. Caller holds [lock]. */
    private fun publishLocked() {
        val now = System.currentTimeMillis()
        marks.entries.removeAll { now - it.value.t > WINDOW_MS }
        val out = HashSet<String>()
        for ((k, m) in marks) if (m.f >= DEAD_AFTER && now - m.t < RETRY_AFTER_MS) out += k
        if (out != _dead.value) _dead.value = out
    }

    private fun changedLocked() {
        publishLocked()
        val id = playlistId ?: return
        // Keep the file small even on huge playlists: the most recent failures win.
        val snapshot: Map<String, HealthMark> = if (marks.size <= MAX_MARKS) HashMap(marks)
        else marks.entries.sortedByDescending { it.value.t }.take(MAX_MARKS).associate { it.key to it.value }
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(1_000)
            synchronized(saveLock) {
                runCatching {
                    val target = file(id)
                    if (snapshot.isEmpty()) target.delete()
                    else {
                        val bytes = Net.json.encodeToString(HealthFile.serializer(), HealthFile(snapshot)).toByteArray()
                        DiskIo.writeAtomic(target) { it.write(bytes) }
                    }
                }
            }
        }
    }

    private fun offlineNow(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !NetworkMonitor.online.value

    // ---------------------------------------------------------------- manual group check

    /**
     * Checks [channels] ONE AT A TIME (one connection, ~4 s timeout each): opens the stream, reads a
     * few KB, hangs up. Stops on [stopCheck] (called whenever playback starts), when the provider
     * refuses the connection, or when the network/VPN isn't usable. Never runs by itself.
     */
    fun startCheck(label: String, channels: List<CatalogItem>, urlsFor: (CatalogItem) -> List<String>) {
        val list = channels.toList()
        synchronized(checkLock) {
            checkJob?.cancel()
            probeCall?.cancel()
            val gen = ++checkGen
            _check.value = CheckProgress(label, 0, list.size, 0)
            checkJob = scope.launch {
                delay(1_000) // let the provider release the preview's connection first
                var offline = 0
                for ((i, ch) in list.withIndex()) {
                    ensureActive()
                    val stop = when {
                        offlineNow() -> "No network connection. Check stopped."
                        !VpnGate.canPlay() -> VpnGate.BLOCKED_MESSAGE
                        else -> null
                    }
                    if (stop != null) { post(gen, CheckProgress(label, i, list.size, offline, finished = true, note = stop)); return@launch }
                    post(gen, CheckProgress(label, i, list.size, offline, current = ch.title))
                    val result = probeChannel(runCatching { urlsFor(ch) }.getOrDefault(emptyList()).take(3))
                    ensureActive()
                    when (result) {
                        Probe.OK -> recordSuccess(ch.key)
                        Probe.DEAD -> { offline++; markDead(ch.key) }
                        Probe.REFUSED -> {
                            post(gen, CheckProgress(label, i, list.size, offline, finished = true,
                                note = "The provider refused the connection (connection limit?). Check stopped."))
                            return@launch
                        }
                    }
                    delay(300)
                }
                post(gen, CheckProgress(label, list.size, list.size, offline, finished = true))
            }
        }
    }

    /** Stops a running check at once (closes its connection) and keeps the result on screen. */
    fun stopCheck(note: String? = null) {
        synchronized(checkLock) {
            val running = checkJob?.isActive == true
            checkJob?.cancel()
            checkJob = null
            probeCall?.cancel()
            checkGen++
            val cur = _check.value
            if (running && cur != null && !cur.finished) _check.value = cur.copy(finished = true, current = null, note = note ?: "Stopped.")
        }
    }

    /** Stops the check (if any) and forgets its result. */
    fun dismissCheck() {
        stopCheck()
        _check.value = null
    }

    private fun post(gen: Int, p: CheckProgress) {
        synchronized(checkLock) { if (gen == checkGen) _check.value = p }
    }

    private fun probeChannel(urls: List<String>): Probe {
        for (u in urls) {
            when (probeUrl(u)) {
                Probe.OK -> return Probe.OK
                Probe.REFUSED -> return Probe.REFUSED
                Probe.DEAD -> Unit
            }
        }
        return Probe.DEAD
    }

    /** Blocking. OK = the stream answered with data; DEAD = error/timeout/no data; REFUSED = provider said no. */
    private fun probeUrl(url: String): Probe {
        val req = runCatching { Net.request(url, mapOf("Connection" to "close")) }.getOrNull() ?: return Probe.DEAD
        val call = probeClient.newCall(req)
        probeCall = call
        return try {
            call.execute().use { r ->
                when {
                    r.code in REFUSED_CODES -> Probe.REFUSED
                    !r.isSuccessful -> Probe.DEAD
                    else -> {
                        val input = r.body?.byteStream()
                        if (input == null) Probe.DEAD else {
                            val buf = ByteArray(4096)
                            var total = 0
                            var playlist = false
                            while (total < PROBE_BYTES) {
                                val n = input.read(buf)
                                if (n < 0) break
                                if (total == 0 && n >= 7 && String(buf, 0, 7, Charsets.US_ASCII) == "#EXTM3U") playlist = true
                                total += n
                            }
                            // HLS answers with a short playlist; MPEG-TS must deliver real bytes.
                            if (total >= PROBE_BYTES || (playlist && total > 0)) Probe.OK else Probe.DEAD
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            Probe.DEAD
        } finally {
            if (probeCall === call) probeCall = null
        }
    }

    private companion object {
        const val FILE_PREFIX = "health_"
        /** One failure after every retry and source is enough: dead channels are of no interest at all. */
        const val DEAD_AFTER = 1
        const val WINDOW_MS = 3 * 86_400_000L
        const val RETRY_AFTER_MS = 86_400_000L
        const val MAX_MARKS = 4_000
        const val PROBE_BYTES = 8 * 1024
        /** Answers that mean "not now / not you" rather than "channel is down" (connection limits etc.). */
        val REFUSED_CODES = setOf(401, 403, 429, 458, 509)
    }
}
