package app.reelbox.tv

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.ReelboxApp

class MainActivity : ComponentActivity() {

    /** Screens that need raw remote keys (the player) install a handler here.
     *  Return true to consume the event. */
    var keyInterceptor: ((KeyEvent) -> Boolean)? = null

    private val vm: AppViewModel by viewModels()

    private val storagePermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        afterStoragePermission()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ReelboxApp(vm) }
        // Ask once for access to the Downloads folder, so a backup can survive uninstall + reinstall.
        val prefs = getSharedPreferences("goldtv_prefs", MODE_PRIVATE)
        if (hasStorage()) afterStoragePermission()
        else if (!prefs.getBoolean("asked_storage", false)) {
            prefs.edit().putBoolean("asked_storage", true).apply()
            askStorage()
        }
    }

    fun hasStorage() = checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun askStorage() {
        if (hasStorage()) afterStoragePermission()
        else runCatching {
            storagePermission.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        }
    }

    /** Fresh install with a backup on the TV: put the user's setup back. Otherwise keep the backup current. */
    private fun afterStoragePermission() {
        if (!hasStorage()) return
        val store = Graph.store
        if (store.state.value.sources.isEmpty()) {
            if (store.restoreBackup()) vm.restored()
        } else store.backupSoon(20_000) // well after start-up, in the background
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (keyInterceptor?.invoke(event) == true) return true
        return super.dispatchKeyEvent(event)
    }

    fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onStop() {
        super.onStop()
        Graph.store.saveNow()
        if (hasStorage() && Graph.store.state.value.sources.isNotEmpty()) Graph.store.backupSoon()
    }
}
