package app.reelbox.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.Graph
import app.reelbox.tv.data.trakt.TraktSync
import app.reelbox.tv.ui.components.TvButton

/** Settings → Trakt: the owner's API app keys, device-code sign-in, status, sync and disconnect. */
@Composable
fun TraktSettings() {
    val state by Graph.store.state.collectAsState()
    val s = state.settings
    val ui by TraktSync.ui.collectAsState()
    val dim = Color.White.copy(alpha = 0.6f)
    val connected = s.traktAccessToken.isNotBlank()

    Column(Modifier.fillMaxWidth()) {
        Text(
            "Trakt", Modifier.padding(top = 30.dp, bottom = 10.dp),
            style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
        )
        Text(
            "Sync with trakt.tv: what you watch is scrobbled, and Trakt's progress, watchlist (→ My list) and watched " +
                "titles come back here every 6 hours.",
            color = dim, fontSize = 13.sp,
        )
        Text(
            "Create a free app at developer.trakt.tv → My Apps (Development), then paste its Client ID below. " +
                "New apps have no Client Secret: leave that box empty unless your app shows one.",
            Modifier.padding(top = 4.dp), color = dim, fontSize = 13.sp,
        )
        Box(Modifier.width(620.dp)) {
            Column {
                Field("Client ID", s.traktClientId) { v -> Graph.store.updateSettings { it.copy(traktClientId = v.trim()) } }
                Field("Client Secret (optional)", s.traktClientSecret, KeyboardType.Password) { v ->
                    Graph.store.updateSettings { it.copy(traktClientSecret = v.trim()) }
                }
            }
        }

        if (connected) {
            Text(
                "Connected as ${s.traktUser.ifBlank { "your Trakt account" }}",
                Modifier.padding(top = 10.dp, bottom = 8.dp), fontWeight = FontWeight.SemiBold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvButton("Sync now", { TraktSync.syncNow() })
                TvButton("Disconnect", { TraktSync.disconnect() })
            }
        } else {
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvButton("Connect", { TraktSync.connect() }, primary = true)
                if (ui.userCode != null) TvButton("Cancel", { TraktSync.cancelConnect() })
            }
        }

        val code = ui.userCode
        if (code != null && !connected) {
            Column(
                Modifier.padding(top = 14.dp).widthIn(max = 760.dp).fillMaxWidth()
                    .background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(12.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("On your phone or computer, go to", color = dim)
                Text(
                    (ui.verifyUrl ?: "https://trakt.tv/activate").removePrefix("https://"),
                    fontSize = 22.sp, fontWeight = FontWeight.Bold,
                )
                Text("and enter this code:", color = dim)
                Text(code, fontSize = 34.sp, fontWeight = FontWeight.Black, letterSpacing = 4.sp, color = MaterialTheme.colorScheme.primary)
            }
        }
        if (ui.message.isNotBlank()) {
            Text(ui.message, Modifier.padding(top = 8.dp), color = dim, fontSize = 13.sp)
        }
    }
}
