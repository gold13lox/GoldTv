package app.reelbox.tv.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Watches the device's network so the app can react when Wi-Fi drops or a VPN
 * (NordVPN etc.) connects, reconnects or switches server.
 *
 * - [online]: there is a usable default network.
 * - [vpnActive]: the default network goes through a VPN.
 * - [changes]: emits whenever the default network changes (new network, VPN up/down,
 *   network lost). The player listens to this to reconnect streams immediately
 *   instead of waiting for a timeout.
 */
object NetworkMonitor {
    private val _online = MutableStateFlow(true)
    private val _vpn = MutableStateFlow(false)
    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val online: StateFlow<Boolean> = _online.asStateFlow()
    val vpnActive: StateFlow<Boolean> = _vpn.asStateFlow()
    val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    @Volatile private var started = false

    fun start(ctx: Context) {
        if (started) return
        started = true
        val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        refresh(cm)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = changed(cm)
            override fun onLost(network: Network) = changed(cm)
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { refresh(cm) }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) } // API 24+
            .onFailure {
                // API 22/23 (old Fire OS): fall back to listening to all networks.
                runCatching {
                    cm.registerNetworkCallback(android.net.NetworkRequest.Builder().build(), cb)
                }
            }
    }

    private fun changed(cm: ConnectivityManager) {
        refresh(cm)
        _changes.tryEmit(Unit)
    }

    private fun refresh(cm: ConnectivityManager) {
        val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
        val wasVpn = _vpn.value
        _online.value = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        _vpn.value = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        if (wasVpn != _vpn.value) _changes.tryEmit(Unit)
    }
}
