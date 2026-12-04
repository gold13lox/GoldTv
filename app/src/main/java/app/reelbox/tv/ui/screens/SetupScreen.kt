package app.reelbox.tv.ui.screens

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.data.PhoneLoginServer
import app.reelbox.tv.data.SourceConfig
import app.reelbox.tv.data.SourceType
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.components.Chip
import app.reelbox.tv.ui.components.TvButton
import app.reelbox.tv.ui.components.VSpace

/** Add a playlist: Xtream Codes or M3U, typed on the TV or sent from a phone. */
@Composable
fun SetupScreen(vm: AppViewModel, onDone: (() -> Unit)? = null) {
    var type by remember { mutableStateOf(SourceType.XTREAM) }
    var name by remember { mutableStateOf("My playlist") }
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var m3u by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf("") }
    var tmdb by remember { mutableStateOf("") }
    var omdb by remember { mutableStateOf("") }
    var phoneUrl by remember { mutableStateOf<String?>(null) }
    // First run: nothing else on screen is focused, so the remote needs a starting point.
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    fun submit(cfg: SourceConfig, t: String, o: String) {
        vm.addSource(cfg, t, o)
        onDone?.invoke()
    }

    DisposableEffect(Unit) {
        val main = Handler(Looper.getMainLooper())
        val srv = PhoneLoginServer { f ->
            main.post {
                val cfg = if (f["type"] == "m3u") {
                    SourceConfig(SourceType.M3U, f["name"].orEmpty().ifBlank { "My playlist" }, f["m3u"].orEmpty().trim(), epgUrl = f["epg"].orEmpty().trim())
                } else {
                    SourceConfig(
                        SourceType.XTREAM, f["name"].orEmpty().ifBlank { "My playlist" }, f["server"].orEmpty().trim(),
                        f["username"].orEmpty().trim(), f["password"].orEmpty().trim(), f["epg"].orEmpty().trim(),
                    )
                }
                if (cfg.url.isNotBlank()) submit(cfg, f["tmdb"].orEmpty().trim(), f["omdb"].orEmpty().trim())
            }
        }
        phoneUrl = srv.start()
        onDispose { srv.stop() }
    }

    Row(Modifier.fillMaxSize().padding(48.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
            Text("Add your playlist", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(
                "GoldTv contains no channels or content. Bring your own Xtream Codes login or M3U link.",
                color = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(top = 6.dp, bottom = 18.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Chip("Xtream Codes", type == SourceType.XTREAM, { type = SourceType.XTREAM }, Modifier.focusRequester(firstFocus))
                Chip("M3U link", type == SourceType.M3U, { type = SourceType.M3U })
            }
            VSpace(12.dp)
            Field("Playlist name", name) { name = it }
            if (type == SourceType.XTREAM) {
                Field("Server URL (http://host:port)", server, KeyboardType.Uri) { server = it }
                Field("Username", user) { user = it }
                Field("Password", pass, KeyboardType.Password) { pass = it }
            } else {
                Field("M3U URL", m3u, KeyboardType.Uri) { m3u = it }
            }
            Field("EPG / XMLTV URL (optional)", epg, KeyboardType.Uri) { epg = it }
            Field("TMDB API key (optional, for ratings & artwork)", tmdb) { tmdb = it }
            Field("OMDb API key (optional, for IMDb & Rotten Tomatoes)", omdb) { omdb = it }
            VSpace(16.dp)
            TvButton("Load playlist", primary = true, onClick = {
                val cfg = if (type == SourceType.XTREAM) SourceConfig(SourceType.XTREAM, name, server.trim(), user.trim(), pass.trim(), epg.trim())
                else SourceConfig(SourceType.M3U, name, m3u.trim(), epgUrl = epg.trim())
                if (cfg.url.isBlank()) vm.say("Enter a server or M3U URL first") else submit(cfg, tmdb.trim(), omdb.trim())
            })
        }
        Column(
            Modifier.width(380.dp).background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(16.dp)).padding(28.dp),
        ) {
            Text("Easier: use your phone", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            VSpace(12.dp)
            Text("On a phone connected to the same Wi-Fi, open:", color = Color.White.copy(alpha = 0.7f))
            VSpace(10.dp)
            Text(phoneUrl ?: "(couldn't find this TV's network address)", fontSize = 24.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
            VSpace(10.dp)
            Text("Fill in the form and tap Send. This screen will continue by itself.", color = Color.White.copy(alpha = 0.7f))
            VSpace(24.dp)
            Text(
                "API keys are free: themoviedb.org → Settings → API, and omdbapi.com/apikey.aspx. Without them the app uses your provider's info.",
                color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp,
            )
        }
    }
}

@Composable
fun Field(label: String, value: String, kb: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = kb),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
}
