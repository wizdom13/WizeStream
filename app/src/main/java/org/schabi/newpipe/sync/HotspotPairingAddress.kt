/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.sync

import android.net.ConnectivityManager
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException

/**
 * A tethering downlink may have no ConnectivityManager Network of its own. Only consider
 * private broadcast Wi-Fi addresses outside the managed uplinks for pairing advertisements.
 * Never use this fallback to authorize background work or expand peer discovery.
 */
internal object HotspotPairingAddress {
    private val wifiInterface = Regex("(?:wlan|swlan|ap|softap|wifi_ap)[0-9]+")

    @Suppress("DEPRECATION")
    fun fallback(manager: ConnectivityManager): List<Inet4Address> = try {
        val managed = manager.allNetworks.map { manager.getLinkProperties(it) ?: throw SocketException() }
        val names = managed.mapNotNull { it.interfaceName }.toSet()
        val addresses = managed.flatMap { link -> link.linkAddresses.map { it.address } }.toSet()
        NetworkInterface.getNetworkInterfaces()?.asSequence().orEmpty()
            .filter { it.name !in names && wifiInterface.matches(it.name) }
            .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
            .flatMap { device ->
                device.interfaceAddresses.asSequence().mapNotNull { link ->
                    candidate(device.name, link.address, link.broadcast, link.networkPrefixLength.toInt(), addresses)
                }
            }
            .distinct()
            .toList()
    } catch (_: SocketException) {
        emptyList()
    } catch (_: SecurityException) {
        emptyList()
    }

    internal fun candidate(
        name: String,
        address: InetAddress?,
        broadcast: InetAddress?,
        prefix: Int,
        managed: Set<InetAddress>
    ): Inet4Address? {
        if (!wifiInterface.matches(name) || prefix !in 16..30) return null
        if (address !is Inet4Address || !address.isSiteLocalAddress || address in managed) return null
        if (broadcast !is Inet4Address || address == broadcast) return null
        val hostMask = -1 ushr prefix
        val bits = address.bits()
        if ((bits and hostMask) == 0 || (bits or hostMask) != broadcast.bits()) return null
        return address
    }

    private fun Inet4Address.bits(): Int = address.fold(0) { bits, byte -> (bits shl 8) or (byte.toInt() and 0xff) }
}
