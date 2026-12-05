package app.reelbox.tv.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** All user state (playlists, profiles, history, settings) in one JSON file. */
class UserStore(context: Context) {
    private val appContext = context.applicationContext
    private val file = File(context.filesDir, "state.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var saveJob: Job? = null

    val state = MutableStateFlow(load())

    private fun load(): AppState = runCatching {
        if (file.exists()) Net.json.decodeFromString(AppState.serializer(), file.readText()) else AppState()
    }.getOrElse { AppState() }

    fun update(f: (AppState) -> AppState) {
        state.update(f)
        saveJob?.cancel()
        saveJob = scope.launch { delay(400); saveNow(); autoBackup() }
    }

    fun updateSettings(f: (AppSettings) -> AppSettings) = update { it.copy(settings = f(it.settings)) }

    fun updateProfile(profileId: String, f: (ProfileData) -> ProfileData) = update {
        it.copy(profileData = it.profileData + (profileId to f(it.profileData[profileId] ?: ProfileData())))
    }

    fun data(profileId: String): ProfileData = state.value.profileData[profileId] ?: ProfileData()

    @Synchronized
    fun saveNow() {
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(Net.json.encodeToString(AppState.serializer(), state.value))
            tmp.renameTo(file)
        }
    }

    private var lastBackup = 0L

    /** Keeps the Downloads backup fresh (at most once a minute, plus right after the first playlist is added). */
    private fun autoBackup() {
        if (state.value.sources.isEmpty()) return
        val now = System.currentTimeMillis()
        if (lastBackup != 0L && now - lastBackup < 60_000) return
        lastBackup = now
        backupNow()
    }

    /** Same as [backupNow] but off the main thread, after [delayMs] (launch and leaving the app must never wait for it). */
    fun backupSoon(delayMs: Long = 0) {
        scope.launch { if (delayMs > 0) delay(delayMs); runCatching { synchronized(backupLock) { backupNow() } } }
    }
    private val backupLock = Any()

    /** Writes the backup copy (settings plus the small profile photos). Returns null on success, else a plain reason. */
    fun backupNow(): String? {
        val st = state.value
        if (st.sources.isEmpty()) return "Nothing to back up yet: add a playlist first"
        val text = buildString {
            append(Net.json.encodeToString(AppState.serializer(), st))
            append(AVATAR_MARK)
            st.profiles.mapNotNull { it.avatar }.distinct().forEach { name ->
                runCatching {
                    val f = Avatars.file(appContext, name) ?: return@runCatching
                    if (f.length() < 600_000) append(name).append(' ')
                        .append(android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP)).append('\n')
                }
            }
        }
        return Backup.write(appContext, text)
    }

    /** Loads the backup copy if there is one. Returns true when the state was replaced. */
    fun restoreBackup(): Boolean {
        val text = Backup.read(appContext) ?: return false
        val json = text.substringBefore(AVATAR_MARK)
        val restored = runCatching { Net.json.decodeFromString(AppState.serializer(), json) }.getOrNull() ?: return false
        if (restored.sources.isEmpty()) return false
        if (AVATAR_MARK in text) text.substringAfter(AVATAR_MARK).lineSequence().forEach { line ->
            runCatching {
                val name = line.substringBefore(' ')
                if (name.isBlank() || '/' in name || ' ' !in line) return@runCatching
                File(Avatars.dir(appContext), name).writeBytes(android.util.Base64.decode(line.substringAfter(' '), android.util.Base64.NO_WRAP))
            }
        }
        state.value = restored
        saveNow()
        return true
    }

    private companion object { const val AVATAR_MARK = "\n@@GOLDTV-PHOTOS@@\n" }
}
