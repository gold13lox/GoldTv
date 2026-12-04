package app.reelbox.tv.net

import okhttp3.Dns
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * System DNS with two small VPN-friendly tweaks:
 *  1. If a lookup fails, wait a moment and try once more. While a VPN reconnects or switches
 *     server, DNS often fails for a second or two; one retry turns that into a short delay
 *     instead of a "can't load" error.
 *  2. IPv4 addresses first. Many VPN setups don't carry IPv6, and OkHttp tries addresses one
 *     after another, so an unreachable IPv6 address first means waiting out a connect timeout.
 *     Nothing is removed: IPv6 addresses are still tried after the IPv4 ones.
 */
object VpnFriendlyDns : Dns {
    private const val RETRY_DELAY_MS = 750L

    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = try {
            Dns.SYSTEM.lookup(hostname)
        } catch (first: UnknownHostException) {
            try {
                Thread.sleep(RETRY_DELAY_MS)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt() // call was cancelled
                throw first
            }
            Dns.SYSTEM.lookup(hostname)
        }
        return addresses.sortedBy { if (it is Inet4Address) 0 else 1 } // stable: keeps resolver order within each family
    }
}
