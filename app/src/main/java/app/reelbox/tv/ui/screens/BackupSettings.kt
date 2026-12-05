package app.reelbox.tv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.Graph
import app.reelbox.tv.MainActivity
import app.reelbox.tv.data.Backup
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.components.TvButton

/** Settings → Backup: keeps a copy in Downloads so you can uninstall/reinstall GoldTv (refreshes the TV icon). */
@Composable
fun BackupSettings(vm: AppViewModel) {
    val ctx = LocalContext.current
    val activity = ctx as? MainActivity
    val dim = Color.White.copy(alpha = 0.6f)
    var status by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth()) {
        Text(
            "Backup (for reinstalling)", Modifier.padding(top = 24.dp, bottom = 8.dp),
            style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
        )
        Text(
            "GoldTv keeps a copy of your playlists, profiles, favourites and settings in the Music folder (GoldTv/${Backup.NAME}: it looks like a music file but is only your settings). " +
                "If you uninstall and reinstall GoldTv (this makes the TV home screen show the new icon), it puts everything back by itself the first time it opens. " +
                "The file stays on this TV and contains your playlist login, so don't share it.",
            color = dim, fontSize = 13.sp,
        )
        if (activity != null && !activity.hasStorage()) {
            Text("Storage access is off, so no backup is being kept. Press Allow storage access.", Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
        }
        status?.let { Text(it, Modifier.padding(top = 4.dp), fontSize = 13.sp) }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (activity != null && !activity.hasStorage()) TvButton("Allow storage access", { activity.askStorage() }, primary = true)
            TvButton("Back up now", {
                status = if (activity?.hasStorage() == false) "Allow storage access first" else Graph.store.backupNow() ?: "Backed up to Music/GoldTv/${Backup.NAME}"
            })
            TvButton("Restore from backup", {
                status = if (Backup.exists(ctx) && Graph.store.restoreBackup()) { vm.restored(); null } else "No usable backup found"
            })
        }
    }
}
