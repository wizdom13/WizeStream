/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedProxyLatencyTest {
    @Test
    fun reportsConnectDurationWithoutCountingResolutionOrInventingPing() {
        var nanos = 100_000_000L
        val result = SavedProxyLatency.elapsed({ nanos }) { nanos += 42_000_000L }
        assertEquals(42L, result.millis)
    }

    @Test
    fun opensAndClosesOnlyTheSelectedTcpEndpoint() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            Socket().use { socket ->
                val result = SavedProxyLatency.elapsed {
                    socket.connect(server.localSocketAddress, 1_000)
                }
                assertTrue(socket.isConnected)
                assertTrue(result.millis >= 0)
            }
            server.soTimeout = 1_000
            server.accept().use { accepted ->
                accepted.soTimeout = 1_000
                assertEquals(-1, accepted.getInputStream().read())
            }
        }
    }
}
