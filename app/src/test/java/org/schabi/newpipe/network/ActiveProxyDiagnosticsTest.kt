/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

class ActiveProxyDiagnosticsTest {
    @Test
    fun absentAndIncompatibleRoutesDoNotOpenSockets() {
        val socks = SavedProxyEndpoint.new("Test", SavedProxyEndpoint.Protocol.SOCKS5, "127.0.0.1", 1080)
        val unexpected: (SavedProxyEndpoint) -> SavedProxyLatency.Result = {
            fail("A blocked route must never open a socket")
            SavedProxyLatency.Result.Unavailable
        }
        assertSame(ActiveProxyDiagnostics.Result.NotConfigured, ActiveProxyDiagnostics.measure(null, false, unexpected))
        assertSame(ActiveProxyDiagnostics.Result.SocksIncompatibleWithRequiredVpn, ActiveProxyDiagnostics.measure(socks, true, unexpected))
    }

    @Test
    fun systemDefaultRouteCanProbeSocksAndVpnBoundRouteCanProbeHttp() {
        val socks = SavedProxyEndpoint.new("Test", SavedProxyEndpoint.Protocol.SOCKS5, "10.64.0.1", 1080)
        val http = SavedProxyEndpoint.new("Test", SavedProxyEndpoint.Protocol.HTTP, "127.0.0.1", 8080)
        for ((endpoint, required) in listOf(socks to false, http to true)) {
            val result = ActiveProxyDiagnostics.measure(endpoint, required) {
                assertSame(endpoint, it)
                SavedProxyLatency.Result.Connected(15)
            }
            assertEquals(ActiveProxyDiagnostics.Result.Measured(SavedProxyLatency.Result.Connected(15)), result)
        }
    }
}
