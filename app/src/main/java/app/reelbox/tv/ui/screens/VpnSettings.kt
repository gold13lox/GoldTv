package app.reelbox.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.Graph
import app.reelbox.tv.data.AppSettings
import app.reelbox.tv.net.VpnGate
import app.reelbox.tv.ui.components.Chip
import app.reelbox.tv.ui.components.VpnOffColor
import app.reelbox.tv.ui.components.VpnOnColor

private val VPN_TIPS = listOf(
    "Use the NordLynx protocol. It's the fastest and reconnects quickest.",
    "Pick a nearby server (Vancouver or Seattle in western Canada). Closer means less lag.",
    "Split tunneling lets you choose which apps use the VPN: handy to keep other apps off it, or to " +
        "leave Reelbox out if your provider blocks VPN addresses (then switch off \"Only play when a VPN is on\").",
    "If a stream lags or keeps buffering, try a different server. Reelbox drops old connections " +
        "and reconnects by itself when the VPN switches.",
)

/** Settings → VPN: status, badge and require-VPN toggles, NordVPN tips. */
@Composable
fun VpnSettings() {
    val state by Graph.store.state.collectAsState()
    val vpnOn by VpnGate.vpnActive.collectAsState()
    val s = state.settings
    fun set(f: (AppSettings) -> AppSettings) = Graph.store.updateSettings(f)

    Column(Modifier.fillMaxWidth()) {
        Text(
            "VPN", Modifier.padding(top = 30.dp, bottom = 10.dp),
            style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(if (vpnOn) VpnOnColor else VpnOffColor, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(if (vpnOn) "Connected through a VPN" else "No VPN detected", fontWeight = FontWeight.SemiBold)
        }

        VpnLabel("Show VPN status on the menu")
        VpnChoices(listOf(true to "Show", false to "Hide"), s.showVpnBadge) { v -> set { it.copy(showVpnBadge = v) } }

        VpnLabel("Only play when a VPN is on")
        VpnChoices(listOf(false to "Off", true to "On"), s.requireVpn) { v -> set { it.copy(requireVpn = v) } }
        if (s.requireVpn && !vpnOn) {
            Text(
                "Playback is blocked until the VPN connects.",
                Modifier.padding(top = 6.dp), color = VpnOffColor, fontSize = 13.sp,
            )
        }

        Column(
            Modifier.padding(top = 16.dp).widthIn(max = 760.dp).fillMaxWidth()
                .background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(12.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Tips for NordVPN on Fire TV", fontWeight = FontWeight.SemiBold)
            VPN_TIPS.forEach { tip ->
                Text("•  $tip", color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun VpnLabel(text: String) {
    Text(text, Modifier.padding(top = 12.dp, bottom = 6.dp), color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp)
}

@Composable
private fun <T> VpnChoices(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) -> Chip(label, v == selected, { onPick(v) }) }
    }
}
