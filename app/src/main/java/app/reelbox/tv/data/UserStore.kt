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

    /** Writes the backup copy. Returns null on success, else a plain reason. */
    fun backupNow(): String? {
        if (state.value.sources.isEmpty()) return "Nothing to back up yet: add a playlist first"
        return Backup.write(appContext, Net.json.encodeToString(AppState.serializer(), state.value))
    }

    /** Loads the backup copy if there is one. Returns true when the state was replaced. */
    fun restoreBackup(): Boolean {
        val text = Backup.read(appContext) ?: return false
        val restored = runCatching { Net.json.decodeFromString(AppState.serializer(), text) }.getOrNull() ?: return false
        if (restored.sources.isEmpty()) return false
        state.value = restored
        saveNow()
        return true
    }
}
