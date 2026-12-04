package app.reelbox.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.reelbox.tv.net.VpnGate

val VpnOnColor = Color(0xFF3DDC84)
val VpnOffColor = Color(0xFFF5A623)

/** Small "VPN on / VPN off" pill. Hidden when Settings → VPN → status badge is off. */
@Composable
fun VpnBadge(modifier: Modifier = Modifier) {
    val state by Graph.store.state.collectAsState()
    val on by VpnGate.vpnActive.collectAsState()
    if (!state.settings.showVpnBadge) return
    Row(
        modifier.background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(if (on) VpnOnColor else VpnOffColor, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(
            if (on) "VPN on" else "VPN off",
            color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        )
    }
}
