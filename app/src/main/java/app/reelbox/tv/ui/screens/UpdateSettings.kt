package app.reelbox.tv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.data.Updater
import app.reelbox.tv.ui.components.TvButton

/** Settings → App updates: installed version, check, and one-press install (no Downloader needed). */
@Composable
fun UpdateSettings() {
    val ui by Updater.ui.collectAsState()
    val dim = Color.White.copy(alpha = 0.6f)
    Column(Modifier.fillMaxWidth()) {
        Text(
            "App updates", Modifier.padding(top = 24.dp, bottom = 8.dp),
            style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
        )
        Text("Installed: GoldTv ${ui.installedName.ifBlank { "?" }}", fontSize = 14.sp)
        if (ui.updateAvailable) {
            Text(
                "New version available: ${ui.latestName}", Modifier.padding(top = 2.dp),
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
            )
        }
        val status = ui.message?.let { m -> ui.progress?.let { "$m ${(it * 100).toInt()}%" } ?: m }
        if (status != null) Text(status, Modifier.padding(top = 2.dp), color = dim, fontSize = 13.sp)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (ui.updateAvailable) TvButton("Install update", { Updater.install() }, primary = true)
            TvButton("Check for updates", { Updater.checkNow() })
        }
        Text(
            "Updates install over the current version: your playlists, keys and favourites stay.",
            Modifier.padding(top = 6.dp), color = dim, fontSize = 12.sp,
        )
    }
}
