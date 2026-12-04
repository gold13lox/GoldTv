package app.reelbox.tv.net

import app.reelbox.tv.data.Net
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide reactions to network changes. Installed once, the first time [Net] is used.
 *
 * When the default network changes (Wi-Fi drop, VPN connect/disconnect, VPN server switch),
 * every idle pooled socket is closed so the next request opens a fresh connection through the
 * new route instead of writing into a dead tunnel and hanging until a timeout. A VPN switch
 * arrives as a burst of changes, so the pool is flushed again shortly after the burst settles
 * to catch any connection opened mid-switch.
 */
object NetworkHooks {
    /** Lives as long as the process; also used by [VpnGate] for its shared flows. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val installed = AtomicBoolean(false)

    fun install() {
        if (!installed.compareAndSet(false, true)) return
        scope.launch {
            NetworkMonitor.changes.collectLatest {
                Net.evictConnections()
                delay(1_500)
                Net.evictConnections()
            }
        }
    }
}
