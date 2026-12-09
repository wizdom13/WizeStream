/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import java.io.IOException
import java.net.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SavedProxyActivationTest {
    @Test
    fun selectedEndpointUsesOnlyItsOwnCredentialSlot() {
        val first = SavedProxyEndpoint.new("Office", SavedProxyEndpoint.Protocol.HTTP, "proxy.example.org", 8080, "first")
        val second = SavedProxyEndpoint.new("Travel", SavedProxyEndpoint.Protocol.SOCKS5, "proxy.example.org", 8080, "second")
        val requested = mutableListOf<String>()
        val route = SavedProxyActivation.resolve(second.id, { listOf(first, second) }) {
            requested.add(it)
            "fixture"
        }
        assertEquals(listOf(second.id), requested)
        assertEquals(Proxy.Type.SOCKS, route.type)
        assertEquals("second", route.username)
        assertEquals("fixture", route.password)
    }

    @Test
    fun missingOrUnreadableEndpointFailsClosed() {
        val sources = listOf<() -> List<SavedProxyEndpoint>>({ emptyList() }, { throw IOException("fixture") })
        sources.forEach { source ->
            val route = SavedProxyActivation.resolve("missing", source) { error("Unexpected credential lookup") }
            assertEquals(Proxy.Type.HTTP, route.type)
            assertEquals("127.0.0.1", route.host)
            assertEquals(1, route.port)
            assertNull(route.password)
        }
    }
}
