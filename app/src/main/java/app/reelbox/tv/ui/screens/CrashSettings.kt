package app.reelbox.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.data.CrashReports
import app.reelbox.tv.ui.components.TvButton

/** Settings → Crash reports: how many were saved, a peek at the newest, and how to send it. */
@Composable
fun CrashSettings() {
    var refresh by remember { mutableIntStateOf(0) }
    val reports = remember(refresh) { CrashReports.list() }
    var open by remember { mutableStateOf(false) }
    val dim = Color.White.copy(alpha = 0.6f)
    Column(Modifier.fillMaxWidth()) {
        Text(
            "Crash reports", Modifier.padding(top = 30.dp, bottom = 8.dp),
            style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
        )
        if (reports.isEmpty()) {
            Text("No crashes recorded.", color = dim, fontSize = 14.sp)
        } else {
            Text(
                "${reports.size} saved. To send one to Claude: open the Phone remote page on your phone, tap Report, then Copy and paste it into the chat.",
                color = dim, fontSize = 13.sp,
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvButton(if (open) "Hide newest" else "Show newest", { open = !open })
                TvButton("Clear", { CrashReports.clear(); open = false; refresh++ })
            }
            if (open) {
                Text(
                    CrashReports.latestText().orEmpty().lines().take(28).joinToString("\n"),
                    Modifier.padding(top = 8.dp).fillMaxWidth().background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(8.dp)).padding(12.dp),
                    fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color.White.copy(alpha = 0.85f),
                )
            }
        }
    }
}
