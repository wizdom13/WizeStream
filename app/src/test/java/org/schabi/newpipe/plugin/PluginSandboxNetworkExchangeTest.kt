/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import java.io.IOException
import java.net.InetAddress
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSandboxNetworkExchangeTest {
    private val identity = PluginSandboxBrokerPolicy.Identity("fixture", "digest", "profile", 1)

    private fun policy() = PluginSandboxBrokerPolicy(
        identity,
        emptySet(),
        emptySet(),
        setOf("https://media.example.com")
    ) { identity }

    @Test
    fun rejectedRequestAndRouteNeverReachDnsOrTransport() {
        var touched = false
        PluginSandboxNetworkExchange(policy(), 1, { false }) {
            touched = true
            error("Unexpected lookup")
        }.use { broker ->
            assertThrows(IOException::class.java) { broker.execute("GET", "https://media.example.com/") }
            assertThrows(IOException::class.java) { broker.execute("POST", "https://media.example.com/") }
            assertFalse(touched)
        }
    }

    @Test
    fun retiredExchangeCannotStartAnotherRequest() {
        val gate = policy()
        val broker = PluginSandboxNetworkExchange(gate, 1, { true }) { error("Unexpected lookup") }
        broker.close()
        assertThrows(IOException::class.java) { broker.execute("GET", "https://media.example.com/") }
        assertFalse(gate.allowsResponse(1))
    }

    @Test
    fun onlyPublicIpv4AddressesAreAdmitted() {
        listOf(
            "0.0.0.0", "10.0.0.1", "100.64.0.1", "127.0.0.1", "169.254.169.254",
            "172.16.0.1", "192.0.0.1", "192.0.2.1", "192.168.0.1", "198.18.0.1",
            "198.51.100.1", "203.0.113.1", "224.0.0.1", "::1", "2001:db8::1"
        ).forEach { literal ->
            assertFalse(literal, PluginSandboxNetworkExchange.isPublicIpv4(InetAddress.getByName(literal)))
        }
        assertTrue(PluginSandboxNetworkExchange.isPublicIpv4(InetAddress.getByName("8.8.8.8")))
    }

    @Test
    fun responseReaderAcceptsExactLimitButRejectsOversize() {
        val bytes = ByteArray(PluginSandboxNetworkExchange.MAX_BODY_BYTES) { it.toByte() }
        assertArrayEquals(bytes, PluginSandboxNetworkExchange.readBounded(bytes.inputStream()))
        assertThrows(IOException::class.java) {
            PluginSandboxNetworkExchange.readBounded((bytes + byteArrayOf(1)).inputStream())
        }
    }
}
