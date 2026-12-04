package app.reelbox.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.reelbox.tv.Graph
import app.reelbox.tv.data.LoadState
import app.reelbox.tv.data.Profile
import app.reelbox.tv.ui.ACCENTS
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.GoldTokens
import app.reelbox.tv.ui.components.Focusable
import app.reelbox.tv.ui.components.TvButton
import app.reelbox.tv.ui.components.VSpace
import java.util.UUID

@Composable
fun ProfilesScreen(vm: AppViewModel) {
    val state by Graph.store.state.collectAsState()
    val load by Graph.catalog.state.collectAsState()
    var pinFor by remember { mutableStateOf<Profile?>(null) }
    var adding by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("Who's watching?", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        VSpace(40.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            state.profiles.forEachIndexed { i, p ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Focusable(
                        onClick = { if (p.pin.isNullOrEmpty()) vm.selectProfile(p) else pinFor = p },
                        modifier = Modifier.size(130.dp).then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                        shape = RoundedCornerShape(16.dp), focusScale = 1.1f,
                    ) {
                        Box(Modifier.fillMaxSize().background(Color(p.color)), contentAlignment = Alignment.Center) {
                            Text(p.name.take(1).uppercase(), fontSize = 56.sp, fontWeight = FontWeight.Black)
                        }
                    }
                    VSpace(10.dp)
                    Text(p.name + (if (p.isKid) " · Kids" else "") + (if (!p.pin.isNullOrEmpty()) " 🔒" else ""), color = Color.White.copy(alpha = 0.8f))
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Focusable(onClick = { adding = true }, modifier = Modifier.size(130.dp), shape = RoundedCornerShape(16.dp), focusScale = 1.1f) {
                    Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                        Text("+", fontSize = 56.sp)
                    }
                }
                VSpace(10.dp)
                Text("Add profile", color = Color.White.copy(alpha = 0.6f))
            }
        }
        VSpace(40.dp)
        when (val l = load) {
            is LoadState.Loading -> Text(l.step, color = Color.White.copy(alpha = 0.6f))
            is LoadState.Failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Couldn't load playlist: ${l.message}", color = Color(0xFFFF8A80))
                VSpace(10.dp)
                TvButton("Try again", { vm.refresh(true) })
            }
            else -> Unit
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

    pinFor?.let { p ->
        PinDialog(onDismiss = { pinFor = null }) { pin ->
            if (pin == p.pin) { pinFor = null; vm.selectProfile(p) } else vm.say("Wrong PIN")
        }
    }
    if (adding) {
        NewProfileDialog(onDismiss = { adding = false }) { name, kid ->
            val color = ACCENTS[state.profiles.size % ACCENTS.size].first
            Graph.store.update { it.copy(profiles = it.profiles + Profile(UUID.randomUUID().toString().take(8), name, color, isKid = kid)) }
            adding = false
        }
    }
}

@Composable
fun PinDialog(onDismiss: () -> Unit, onPin: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.width(360.dp).background(GoldTokens.Elevated, GoldTokens.ShapeL).padding(24.dp)) {
            Text("Enter PIN", style = MaterialTheme.typography.titleLarge)
            Field("PIN", pin, KeyboardType.NumberPassword) { pin = it.filter(Char::isDigit).take(6) }
            VSpace(8.dp)
            TvButton("OK", { onPin(pin) }, primary = true)
        }
    }
}

@Composable
fun NewProfileDialog(onDismiss: () -> Unit, onCreate: (String, Boolean) -> Unit) {
    var name by remember { mutableStateOf("") }
    var kid by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.width(420.dp).background(GoldTokens.Elevated, GoldTokens.ShapeL).padding(24.dp)) {
            Text("New profile", style = MaterialTheme.typography.titleLarge)
            Field("Name", name) { name = it }
            VSpace(8.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                app.reelbox.tv.ui.components.Chip("Kids profile", kid, { kid = !kid })
            }
            VSpace(16.dp)
            TvButton("Create", { if (name.isNotBlank()) onCreate(name.trim(), kid) }, primary = true)
        }
    }
}

