package app.reelbox.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.reelbox.tv.Graph
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.GenreClassifier
import app.reelbox.tv.data.Programme
import app.reelbox.tv.data.RecStatus
import app.reelbox.tv.data.Recorder
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.Screen
import app.reelbox.tv.ui.components.Centered
import app.reelbox.tv.ui.components.Chip
import app.reelbox.tv.ui.components.Focusable
import app.reelbox.tv.ui.components.TvButton
import app.reelbox.tv.ui.components.VSpace
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

private val timeFmt: DateFormat get() = DateFormat.getTimeInstance(DateFormat.SHORT)
private fun hm(t: Long) = timeFmt.format(Date(t))

@Composable
private fun rememberNow(): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(30_000); value = System.currentTimeMillis() }
    }
    return now
}

// ============================ LIVE TV ============================

@Composable
fun LiveTab(vm: AppViewModel) {
    val lib = Graph.library
    val p = vm.profile
    val catalog by Graph.catalog.catalog.collectAsState()
    val state by Graph.store.state.collectAsState()
    val guide by Graph.epg.guide.collectAsState()
    val now = rememberNow()
    val channels = remember(catalog, p) { lib.live(p) }
    val favs = p?.let { state.profileData[it.id]?.favorites }.orEmpty()
    val showProvider = state.settings.showProviderCategories

    val groups = remember(channels, showProvider) {
        val auto = GenreClassifier.LIVE_GROUPS.filter { g -> channels.any { it.genres.firstOrNull() == g } }
        val provider = if (showProvider) channels.flatMap { it.categories }.distinct().sorted() else emptyList()
        listOf("Favorites", "All") + auto + provider.map { "› $it" }
    }
    var group by remember { mutableStateOf("All") }
    val shown = remember(group, channels, favs) {
        when {
            group == "Favorites" -> channels.filter { it.key in favs }
            group == "All" -> channels
            group.startsWith("› ") -> group.removePrefix("› ").let { c -> channels.filter { c in it.categories } }
            else -> channels.filter { it.genres.firstOrNull() == group }
        }
    }
    var actionsFor by remember { mutableStateOf<CatalogItem?>(null) }

    Row(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.width(170.dp).fillMaxHeight(), contentPadding = PaddingValues(vertical = 24.dp, horizontal = 10.dp)) {
            items(groups) { g ->
                Focusable({ group = g }, Modifier.fillMaxWidth().padding(vertical = 2.dp), focusScale = 1.03f) { f ->
                    Text(
                        g, Modifier.fillMaxWidth().background(if (f) Color.White else if (g == group) Color.White.copy(alpha = 0.1f) else Color.Transparent).padding(10.dp),
                        color = if (f) Color.Black else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (g == group) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight().padding(top = 24.dp, end = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("$group · ${shown.size}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TvButton("Multi-view (${state.multiView.size})", { if (state.multiView.isEmpty()) vm.say("Hold OK on channels to add them to multi-view") else vm.push(Screen.MultiView) })
            }
            Text("Hold OK on a channel for favorites, multi-view, recording and start-over.", color = Color.White.copy(alpha = 0.45f), fontSize = 12.sp)
            VSpace(8.dp)
            if (shown.isEmpty()) Centered(if (group == "Favorites") "No favorite channels yet. Hold OK on a channel to add it." else "No channels here")
            else LazyColumn(contentPadding = PaddingValues(bottom = 40.dp)) {
                items(shown, key = { it.key }) { ch ->
                    ChannelRow(ch, guide[ch.key], now, ch.key in favs, onClick = { vm.playLive(ch, shown) }, onLong = { actionsFor = ch })
                }
            }
        }
    }
    actionsFor?.let { ch -> ChannelActions(vm, ch, onDismiss = { actionsFor = null }) }
}

@Composable
private fun ChannelRow(ch: CatalogItem, progs: List<Programme>?, now: Long, fav: Boolean, onClick: () -> Unit, onLong: () -> Unit) {
    val cur = progs?.firstOrNull { now in it.start until it.stop }
    val next = progs?.firstOrNull { it.start >= (cur?.stop ?: now) }
    Focusable(onClick, Modifier.fillMaxWidth().padding(vertical = 3.dp), onLongClick = onLong, focusScale = 1.01f) { f ->
        Row(
            Modifier.fillMaxWidth().background(if (f) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.04f)).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(ch.number?.toString() ?: "", Modifier.width(34.dp), color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp)
            Box(Modifier.size(64.dp, 36.dp).background(Color(0xFF22222A), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                if (ch.poster != null) AsyncImage(model = ch.poster, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(4.dp))
            }
            Column(Modifier.width(170.dp)) {
                Text((if (fav) "♥ " else "") + ch.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    app.reelbox.tv.ui.components.QualityBadge(ch.bestQuality)
                    if (ch.variants.size > 1) Text("${ch.variants.size} sources", fontSize = 11.sp, color = Color.White.copy(alpha = 0.5f))
                    if (ch.archiveDays > 0) Text("Catch-up ${ch.archiveDays}d", fontSize = 11.sp, color = Color(0xFF6AE08A))
                }
            }
            Column(Modifier.weight(1f)) {
                if (cur != null) {
                    Text("${hm(cur.start)}  ${cur.title}", maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                    val fr = ((now - cur.start).toFloat() / (cur.stop - cur.start)).coerceIn(0f, 1f)
                    Box(Modifier.padding(vertical = 4.dp).fillMaxWidth(0.6f).height(3.dp).background(Color.White.copy(alpha = 0.15f))) {
                        Box(Modifier.fillMaxWidth(fr).height(3.dp).background(MaterialTheme.colorScheme.primary))
                    }
                } else Text("No guide data", color = Color.White.copy(alpha = 0.35f), fontSize = 13.sp)
                if (next != null) Text("${hm(next.start)}  ${next.title}", color = Color.White.copy(alpha = 0.5f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
            }
        }
    }
}

@Composable
fun ChannelActions(vm: AppViewModel, ch: CatalogItem, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val state by Graph.store.state.collectAsState()
    val (cur, _) = Graph.epg.nowAndNext(ch.key)
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.width(460.dp).background(Color(0xFF1B1B22), RoundedCornerShape(16.dp)).padding(22.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(ch.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            cur?.let { Text("Now: ${it.title} (until ${hm(it.stop)})", color = Color.White.copy(alpha = 0.6f)) }
            TvButton("▶  Watch", { onDismiss(); vm.playLive(ch) }, primary = true)
            if (cur != null && ch.archiveDays > 0) TvButton("⟲  Start this show over", { onDismiss(); vm.playCatchup(ch, cur) })
            TvButton(if (vm.isFavorite(ch.key)) "Remove from favorites" else "♥  Add to favorites", { vm.toggleFavorite(ch.key); onDismiss() })
            val inMv = ch.key in state.multiView
            TvButton(if (inMv) "Remove from multi-view" else "⊞  Add to multi-view", {
                Graph.store.update { s ->
                    s.copy(multiView = if (inMv) s.multiView - ch.key else (s.multiView + ch.key).takeLast(4))
                }
                vm.say(if (inMv) "Removed from multi-view" else "Added to multi-view (max 4)")
                onDismiss()
            })
            if (cur != null) TvButton("●  Record this show", {
                Recorder.schedule(ctx, ch, cur.title, System.currentTimeMillis(), cur.stop + 120_000); vm.say("Recording ${cur.title}"); onDismiss()
            })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(30, 60, 120).forEach { m ->
                    TvButton("● ${m}m", { Recorder.recordNow(ctx, ch, m); vm.say("Recording for $m minutes"); onDismiss() })
                }
            }
        }
    }
}

// ============================ TV GUIDE ============================

private val MIN_WIDTH: Dp = 3.dp   // 180 min x 3dp = 540dp, fits beside the menu and channel names
private const val WINDOW_MIN = 180

@Composable
fun GuideTab(vm: AppViewModel) {
    val lib = Graph.library
    val catalog by Graph.catalog.catalog.collectAsState()
    val guide by Graph.epg.guide.collectAsState()
    val loading by Graph.epg.loading.collectAsState()
    val now = rememberNow()
    val p = vm.profile
    var start by remember { mutableStateOf(now - now % 1_800_000L) }
    val end = start + WINDOW_MIN * 60_000L
    var group by remember { mutableStateOf("All") }
    var focused by remember { mutableStateOf<Pair<CatalogItem, Programme>?>(null) }
    var recordAsk by remember { mutableStateOf<Pair<CatalogItem, Programme>?>(null) }
    val ctx = LocalContext.current

    val channels = remember(catalog, guide, p, group) {
        lib.live(p).filter { guide.containsKey(it.key) && (group == "All" || it.genres.firstOrNull() == group) }
    }
    if (guide.isEmpty()) {
        Centered(if (loading) "Loading TV guide…" else "No guide data. Add an EPG/XMLTV URL to your playlist under Settings → Playlists.")
        return
    }

    Column(Modifier.fillMaxSize().padding(top = 20.dp)) {
        // Info about the focused programme
        Column(Modifier.padding(horizontal = 24.dp).height(92.dp)) {
            focused?.let { (ch, pr) ->
                Text(pr.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
                Text("${ch.title} · ${hm(pr.start)}–${hm(pr.stop)}", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                Text(pr.desc ?: "", color = Color.White.copy(alpha = 0.7f), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 24.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Chip("◀ Earlier", false, { start -= 3_600_000L }) }
            item { Chip("Now", false, { start = now - now % 1_800_000L }) }
            item { Chip("Later ▶", false, { start += 3_600_000L }) }
            items(listOf("All") + GenreClassifier.LIVE_GROUPS) { g -> Chip(g, group == g, { group = g }) }
        }
        // Time ruler
        Row(Modifier.padding(start = 24.dp + 150.dp)) {
            for (i in 0 until WINDOW_MIN / 30) {
                Text(hm(start + i * 1_800_000L), Modifier.width(MIN_WIDTH * 30), color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
            }
        }
        LazyColumn(contentPadding = PaddingValues(start = 24.dp, bottom = 40.dp)) {
            items(channels, key = { it.key }) { ch ->
                Row(Modifier.height(54.dp).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(ch.title, Modifier.width(146.dp).padding(end = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(4.dp))
                    var cursor = start
                    guide[ch.key].orEmpty().filter { it.stop > start && it.start < end }.forEach { pr ->
                        val s = maxOf(pr.start, start)
                        val e = minOf(pr.stop, end)
                        if (s > cursor) Spacer(Modifier.width(MIN_WIDTH * ((s - cursor) / 60_000L).toInt()))
                        val w = MIN_WIDTH * ((e - s) / 60_000L).toInt().coerceAtLeast(2)
                        val isNow = now in pr.start until pr.stop
                        val past = pr.stop <= now
                        Focusable(
                            onClick = {
                                when {
                                    isNow -> vm.playLive(ch)
                                    past -> vm.playCatchup(ch, pr)
                                    else -> recordAsk = ch to pr
                                }
                            },
                            modifier = Modifier.width(w).fillMaxHeight().padding(end = 2.dp),
                            onFocused = { focused = ch to pr }, focusScale = 1f, shape = RoundedCornerShape(4.dp),
                        ) { f ->
                            Box(
                                Modifier.fillMaxSize().background(
                                    when {
                                        f -> Color.White
                                        isNow -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                                        past -> Color.White.copy(alpha = 0.04f)
                                        else -> Color.White.copy(alpha = 0.09f)
                                    },
                                ).padding(horizontal = 8.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(pr.title, color = if (f) Color.Black else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                            }
                        }
                        cursor = e
                    }
                }
            }
        }
    }

    recordAsk?.let { (ch, pr) ->
        Dialog(onDismissRequest = { recordAsk = null }) {
            Column(Modifier.width(420.dp).background(Color(0xFF1B1B22), RoundedCornerShape(16.dp)).padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(pr.title, style = MaterialTheme.typography.titleLarge)
                Text("${ch.title} · ${hm(pr.start)}–${hm(pr.stop)}", color = Color.White.copy(alpha = 0.6f))
                TvButton("●  Record", {
                    Recorder.schedule(ctx, ch, pr.title, pr.start - 60_000, pr.stop + 180_000)
                    vm.say("Recording scheduled. Keep the device on standby, not unplugged.")
                    recordAsk = null
                }, primary = true)
                TvButton("Cancel", { recordAsk = null })
            }
        }
    }
}

// ============================ RECORDINGS ============================

@Composable
fun RecordingsTab(vm: AppViewModel) {
    val ctx = LocalContext.current
    val state by Graph.store.state.collectAsState()
    val recs = state.recordings.sortedByDescending { it.startAt }
    Column(Modifier.fillMaxSize().padding(32.dp)) {
        Text("Recordings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Record from Live TV (hold OK on a channel) or schedule from the TV Guide.", color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp)
        VSpace(16.dp)
        if (recs.isEmpty()) Centered("No recordings yet")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(recs, key = { it.id }) { r ->
                Row(
                    Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(10.dp)).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(r.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                        Text(
                            "${df.format(Date(r.startAt))} – ${hm(r.endAt)} · ${r.status.name.lowercase().replaceFirstChar { it.uppercase() }}" +
                                (r.error?.let { " ($it)" } ?: ""),
                            color = when (r.status) {
                                RecStatus.RECORDING -> Color(0xFFFF6B6B)
                                RecStatus.FAILED -> Color(0xFFFF8A80)
                                else -> Color.White.copy(alpha = 0.6f)
                            }, fontSize = 13.sp,
                        )
                    }
                    if (r.status == RecStatus.DONE || r.status == RecStatus.RECORDING) TvButton("▶ Play", { vm.playRecording(r) })
                    if (r.status == RecStatus.RECORDING || r.status == RecStatus.SCHEDULED) TvButton("Stop", { Recorder.cancel(ctx, r.id) })
                    TvButton("Delete", { Recorder.delete(ctx, r.id) })
                }
            }
        }
    }
}
