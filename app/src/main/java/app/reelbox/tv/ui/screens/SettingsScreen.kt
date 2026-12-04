package app.reelbox.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.Graph
import app.reelbox.tv.data.AppSettings
import app.reelbox.tv.data.GenreClassifier
import app.reelbox.tv.data.Profile
import app.reelbox.tv.data.Quality
import app.reelbox.tv.data.SourceType
import app.reelbox.tv.ui.ACCENTS
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.FONTS
import app.reelbox.tv.ui.Screen
import app.reelbox.tv.ui.components.Chip
import app.reelbox.tv.ui.components.Focusable
import app.reelbox.tv.ui.components.TvButton
import app.reelbox.tv.ui.components.VSpace

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsTab(vm: AppViewModel) {
    val state by Graph.store.state.collectAsState()
    val s = state.settings
    fun set(f: (AppSettings) -> AppSettings) = Graph.store.updateSettings(f)
    var editing by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 40.dp, vertical = 28.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        // ---------------- Playlists ----------------
        Section("Playlists")
        state.sources.forEachIndexed { i, src ->
            Card {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(src.name + if (i == state.activeSource) "  (active)" else "", fontWeight = FontWeight.SemiBold)
                        Text(
                            (if (src.type == SourceType.XTREAM) "Xtream · ${src.username}@" else "M3U · ") + app.reelbox.tv.data.Net.redact(src.url),
                            color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp, maxLines = 1,
                        )
                    }
                    if (i != state.activeSource) TvButton("Use", {
                        Graph.store.update { it.copy(activeSource = i) }; vm.refresh(false)
                    })
                    TvButton("Refresh", { vm.refresh(true); vm.say("Reloading playlist…") })
                    TvButton("Remove", {
                        Graph.store.update { st ->
                            val list = st.sources.filterIndexed { j, _ -> j != i }
                            st.copy(sources = list, activeSource = 0)
                        }
                        if (Graph.store.state.value.sources.isEmpty()) vm.reset(Screen.Setup) else vm.refresh(false)
                    })
                }
                if (i == state.activeSource) {
                    Field("EPG / XMLTV URL (leave empty to use the provider's)", src.epgUrl, KeyboardType.Uri) { url ->
                        Graph.store.update { st -> st.copy(sources = st.sources.mapIndexed { j, x -> if (j == i) x.copy(epgUrl = url.trim()) else x }) }
                    }
                }
            }
        }
        TvButton("+ Add playlist", { vm.push(Screen.Setup) })

        // ---------------- Profiles ----------------
        Section("Profiles & parental controls")
        state.profiles.forEach { p ->
            Card {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(34.dp).background(Color(p.color), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                        Text(p.name.take(1).uppercase(), fontWeight = FontWeight.Bold)
                    }
                    Text(p.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    TvButton(if (editing == p.id) "Done" else "Edit", { editing = if (editing == p.id) null else p.id })
                    if (state.profiles.size > 1) TvButton("Delete", {
                        Graph.store.update { st -> st.copy(profiles = st.profiles.filterNot { it.id == p.id }, profileData = st.profileData - p.id) }
                    })
                }
                if (editing == p.id) ProfileEditor(p)
            }
        }

        // ---------------- Appearance ----------------
        Section("Appearance")
        Label("Accent colour")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ACCENTS.forEach { (c, _) ->
                Focusable({ set { it.copy(accent = c) } }, Modifier.size(44.dp), shape = RoundedCornerShape(50)) {
                    Box(Modifier.fillMaxSize().background(Color(c)), contentAlignment = Alignment.Center) {
                        if (s.accent == c) Text("✓", color = if (c == 0xFFFFFFFF) Color.Black else Color.White, fontWeight = FontWeight.Black)
                    }
                }
            }
        }
        Label("Card size")
        Choices(listOf(0.8f to "Small", 1f to "Medium", 1.2f to "Large", 1.4f to "Extra large"), s.cardScale) { v -> set { it.copy(cardScale = v) } }
        Label("Text size")
        Choices(listOf(0.9f to "Small", 1f to "Normal", 1.15f to "Large", 1.3f to "Huge"), s.fontScale) { v -> set { it.copy(fontScale = v) } }
        Label("Font")
        Choices(FONTS, s.fontFamily) { v -> set { it.copy(fontFamily = v) } }
        Label("Ratings on posters")
        Choices(listOf(true to "Show", false to "Hide"), s.showRatingsOnCards) { v -> set { it.copy(showRatingsOnCards = v) } }

        // ---------------- Playback ----------------
        Section("Playback")
        Label("Play next episode automatically")
        Choices(listOf(true to "On", false to "Off"), s.autoNextEpisode) { v -> set { it.copy(autoNextEpisode = v) } }
        Label("Skip intros automatically (after you've marked one for a show)")
        Choices(listOf(true to "On", false to "Show a button"), s.autoSkipIntro) { v -> set { it.copy(autoSkipIntro = v) } }
        Label("Highest quality to pick automatically")
        Choices(listOf(Quality.UHD to "4K", Quality.FHD to "1080p", Quality.HD to "720p", Quality.SD to "SD"), s.maxQuality) { v -> set { it.copy(maxQuality = v) } }
        Label("Surround audio (DTS / Dolby)")
        Choices(listOf(false to "Decode on device (works with Bluetooth)", true to "Pass through to receiver/soundbar (HDMI)"), s.audioPassthrough) { v -> set { it.copy(audioPassthrough = v) } }
        Label("Live stream format (Xtream; refresh playlist after changing)")
        Choices(listOf("ts" to "MPEG-TS (.ts)", "m3u8" to "HLS (.m3u8)"), s.liveFormat) { v -> set { it.copy(liveFormat = v) } }
        Label("Show your provider's own channel categories too")
        Choices(listOf(false to "No, just tidy groups", true to "Yes"), s.showProviderCategories) { v -> set { it.copy(showProviderCategories = v) } }

        // ---------------- Metadata ----------------
        SmoothPlaybackSettings()
        VpnSettings()
        // [live-extras-settings]
        // [trakt-settings]
        // [phone-remote-settings]
        Section("Ratings & artwork")
        Text(
            "Free keys: themoviedb.org (Settings → API) and omdbapi.com/apikey.aspx. Without them, the provider's info is used.",
            color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp,
        )
        Box(Modifier.width(620.dp)) {
            Column {
                Field("TMDB API key or read-access token", s.tmdbKey) { v -> set { it.copy(tmdbKey = v.trim()) } }
                Field("OMDb API key (adds IMDb + Rotten Tomatoes)", s.omdbKey) { v -> set { it.copy(omdbKey = v.trim()) } }
                Field("Metadata language (e.g. en-US, de-DE, fr-FR)", s.metadataLanguage) { v -> set { it.copy(metadataLanguage = v.trim()) } }
            }
        }
        Label("Look up the whole library in the background (better genres & sorting)")
        Choices(listOf(true to "On", false to "Only when I open something"), s.enrichInBackground) { v -> set { it.copy(enrichInBackground = v) } }
        VSpace(8.dp)
        TvButton("Apply & reload", { vm.refresh(false); vm.say("Applying…") })

        Section("About")
        Text(
            "GoldTv 0.1 · Free, open source, no ads, no tracking, no account. GoldTv includes no channels or content: it plays the playlists you add.",
            color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp,
        )
        VSpace(60.dp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileEditor(p: Profile) {
    fun upd(f: (Profile) -> Profile) = Graph.store.update { st -> st.copy(profiles = st.profiles.map { if (it.id == p.id) f(it) else it }) }
    Column(Modifier.padding(top = 10.dp)) {
        Box(Modifier.width(520.dp)) { Field("Name", p.name) { v -> upd { it.copy(name = v) } } }
        Label("Kids profile (only family, animation and kids titles)")
        Choices(listOf(false to "Off", true to "On"), p.isKid) { v -> upd { it.copy(isKid = v) } }
        Label("Hide adult categories")
        Choices(listOf(true to "Hide", false to "Show"), p.hideAdult) { v -> upd { it.copy(hideAdult = v) } }
        Box(Modifier.width(320.dp)) {
            Field("PIN to open this profile (empty = none)", p.pin.orEmpty(), KeyboardType.NumberPassword) { v ->
                upd { it.copy(pin = v.filter(Char::isDigit).take(6).ifEmpty { null }) }
            }
        }
        Label("Blocked genres")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GenreClassifier.MOVIE_GENRES.forEach { g ->
                val on = g in p.blockedGenres
                Chip(if (on) "✕ $g" else g, on, { upd { it.copy(blockedGenres = if (on) it.blockedGenres - g else it.blockedGenres + g) } })
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, Modifier.padding(top = 30.dp, bottom = 10.dp), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
}

@Composable
private fun Label(text: String) {
    Text(text, Modifier.padding(top = 12.dp, bottom = 6.dp), color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp)
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(12.dp)).padding(14.dp)) { content() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) -> Chip(label, v == selected, { onPick(v) }) }
    }
}
