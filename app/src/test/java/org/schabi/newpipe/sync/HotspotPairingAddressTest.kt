/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.sync

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HotspotPairingAddressTest {
    @Test
    fun privateDownlinkCanUseANonstandardGateway() {
        for (name in listOf("wlan0", "ap1", "swlan0", "softap0", "wifi_ap0")) {
            assertEquals("192.168.43.137", select(name = name)?.hostAddress)
        }
        assertEquals("10.42.7.1", select(address = "10.42.7.1", broadcast = "10.42.7.15", prefix = 28)?.hostAddress)
    }

    @Test
    fun rejectsManagedUplinksTunnelsAndUnrecognizedInterfaces() {
        for (name in listOf("rmnet_data0", "ccmni0", "tun0", "wg0", "lo", "p2p0", "wlan0-vpn", "eth0")) {
            assertNull(select(name = name))
        }
        assertNull(select(managed = setOf(InetAddress.getByName("192.168.43.137"))))
    }

    @Test
    fun rejectsNonLanOrInconsistentBroadcasts() {
        assertNull(select(address = "8.8.8.1", broadcast = "8.8.8.255"))
        assertNull(select(address = "100.64.0.1", broadcast = "100.64.0.255"))
        assertNull(select(address = "192.168.43.0"))
        assertNull(select(address = "192.168.43.255"))
        assertNull(select(address = "::1"))
        assertNull(select(broadcast = null))
        assertNull(select(broadcast = "192.168.44.255"))
        assertNull(select(prefix = 32))
    }

    private fun select(
        name: String = "wlan0",
        address: String = "192.168.43.137",
        broadcast: String? = "192.168.43.255",
        prefix: Int = 24,
        managed: Set<InetAddress> = emptySet()
    ) = HotspotPairingAddress.candidate(
        name,
        InetAddress.getByName(address),
        broadcast?.let(InetAddress::getByName),
        prefix,
        managed
    )
}
