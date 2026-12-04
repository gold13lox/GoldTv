package app.reelbox.tv.net

import android.os.Build
import app.reelbox.tv.Graph
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.net.NetworkInterface

/**
 * VPN status and the "Only play when VPN is on" rule (Settings → VPN).
 *
 * UI and player code should use this rather than [NetworkMonitor.vpnActive] directly: on
 * Android 5.1 (API 22, old Fire OS) [NetworkMonitor] can't see the VPN, so this also checks
 * for a VPN tunnel interface there.
 */
object VpnGate {
    const val BLOCKED_MESSAGE = "Turn on NordVPN to watch (or switch this off in Settings → VPN)"

    /** The user switched on "Only play when VPN is on". */
    fun required(): Boolean = runCatching { Graph.store.state.value.settings.requireVpn }.getOrDefault(false)

    /** A VPN is carrying this app's traffic right now. */
    fun vpnOnNow(): Boolean =
        NetworkMonitor.vpnActive.value || (Build.VERSION.SDK_INT < Build.VERSION_CODES.M && legacyTunnelUp())

    /** Network playback may start now. */
    fun canPlay(): Boolean = !required() || vpnOnNow()

    /** Live VPN status for badges and settings. */
    val vpnActive: StateFlow<Boolean> by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            NetworkMonitor.vpnActive
        } else {
            flow {
                while (true) {
                    emit(vpnOnNow())
                    delay(5_000)
                }
            }.distinctUntilChanged().stateIn(NetworkHooks.scope, SharingStarted.WhileSubscribed(5_000), false)
        }
    }

    /**
     * True while playback should be stopped: "Only play when VPN is on" is switched on and no VPN
     * is active. Becomes true the moment the VPN drops mid-stream, so the player can collect it
     * and pause/stop with [BLOCKED_MESSAGE].
     */
    val blocked: StateFlow<Boolean> by lazy {
        combine(
            Graph.store.state.map { it.settings.requireVpn }.distinctUntilChanged(),
            vpnActive,
        ) { needsVpn, vpnOn -> needsVpn && !vpnOn }
            .distinctUntilChanged()
            .stateIn(NetworkHooks.scope, SharingStarted.Eagerly, !canPlay())
    }

    /** True for anything fetched over the network (not a local recording or file). */
    fun isNetworkUrl(url: String): Boolean {
        val u = url.trim().lowercase()
        return !(u.isEmpty() || u.startsWith("/") || u.startsWith("file:") || u.startsWith("content:") || u.startsWith("android.resource:"))
    }

    /** Android 5.1 fallback: a VPN app (NordVPN included) creates a tun/ppp/WireGuard interface. */
    private fun legacyTunnelUp(): Boolean = runCatching {
        val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching false
        ifaces.toList().any { nif ->
            val n = nif.name.orEmpty()
            nif.isUp && (n.startsWith("tun") || n.startsWith("ppp") || n.startsWith("wg") || n.startsWith("nordlynx"))
        }
    }.getOrDefault(false)
}
