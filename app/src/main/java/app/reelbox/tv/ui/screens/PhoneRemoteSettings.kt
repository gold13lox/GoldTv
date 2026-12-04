package app.reelbox.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.Graph
import app.reelbox.tv.data.PhoneRemoteServer
import app.reelbox.tv.ui.components.Chip
import app.reelbox.tv.ui.components.TvButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** "http://<tv-ip>:<port>" while the phone remote runs; looked up off the main thread. */
@Composable
private fun phoneRemoteAddress(): String? {
    val port by PhoneRemoteServer.port.collectAsState()
    val address by produceState<String?>(null, port) {
        value = if (port == 0) null else withContext(Dispatchers.IO) { PhoneRemoteServer.address() }
    }
    return address
}

/** Settings → Phone remote: on/off, the address to open on a phone, and the pairing PIN. */
@Composable
fun PhoneRemoteSettings() {
    val state by Graph.store.state.collectAsState()
    val enabled = state.settings.phoneRemoteEnabled
    val port by PhoneRemoteServer.port.collectAsState()
    val pin by PhoneRemoteServer.pin.collectAsState()
    val address = phoneRemoteAddress()
    val dim = Color.White.copy(alpha = 0.6f)

    Column(Modifier.fillMaxWidth()) {
        Text(
            "Phone remote", Modifier.padding(top = 30.dp, bottom = 10.dp),
            style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
        )
        Text(
            "Search with your phone's keyboard (tap its mic to speak), open titles on the TV and use the phone as a remote. " +
                "The phone must be on the same Wi-Fi.",
            color = dim, fontSize = 13.sp,
        )
        Text("Phone remote", Modifier.padding(top = 12.dp, bottom = 6.dp), color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("On", enabled, { Graph.store.updateSettings { it.copy(phoneRemoteEnabled = true) } })
            Chip("Off", !enabled, { Graph.store.updateSettings { it.copy(phoneRemoteEnabled = false) } })
        }
        if (enabled) {
            Column(
                Modifier.padding(top = 16.dp).widthIn(max = 760.dp).fillMaxWidth()
                    .background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(12.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("On your phone, open:", color = dim)
                Text(
                    when {
                        address != null -> address
                        port == 0 -> "Starting…"
                        else -> "(couldn't find this TV's network address)"
                    },
                    fontSize = 24.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("PIN  $pin", fontSize = 24.sp, fontWeight = FontWeight.Black)
                    TvButton("New PIN", { PhoneRemoteServer.newPin() })
                }
                Text("Each phone asks for the PIN once. A new PIN signs out every paired phone.", color = dim, fontSize = 13.sp)
                Text(
                    "Tip: bookmark the page, or use \"Add to Home screen\" in your phone browser's menu so it opens like an app.",
                    color = dim, fontSize = 13.sp,
                )
                Text(
                    "Page won't open while a VPN is on? Allow local network access in the VPN app " +
                        "(in NordVPN: turn off \"Invisibility on LAN\").",
                    color = dim, fontSize = 13.sp,
                )
            }
        }
    }
}

/** One line for the Search tab: where to search from a phone. Shows nothing while the remote is off. */
@Composable
fun PhoneRemoteHint(modifier: Modifier = Modifier) {
    val address = phoneRemoteAddress()
    if (address != null) {
        Text("Search from your phone: $address", modifier, color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp)
    }
}
