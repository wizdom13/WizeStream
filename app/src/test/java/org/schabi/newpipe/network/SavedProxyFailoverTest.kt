/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import java.net.InetSocketAddress
import java.net.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedProxyFailoverTest {
    @Test
    fun authenticatedAlternativesUseOnlyTheirOwnRouteAndCredentialSlot() {
        val active = SavedProxyEndpoint.new("A", SavedProxyEndpoint.Protocol.HTTP, "a.example.org", 8080, "alice")
        val http = SavedProxyEndpoint.new("B", SavedProxyEndpoint.Protocol.HTTP, "b.example.org", 8080, "bob")
        val socks = SavedProxyEndpoint.new("C", SavedProxyEndpoint.Protocol.SOCKS5, "c.example.org", 1080, "carol")
        val passwords = mapOf(active.id to "a-pass", http.id to "b-pass", socks.id to "c-pass")
        val routes = SavedProxyActivation.resolveRoutes(active.id, true, { listOf(active, http, socks) }, passwords::get)
        assertEquals(
            listOf(
                Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(active.host, active.port)),
                Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(http.host, http.port)),
                Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved(socks.host, socks.port))
            ),
            routes.proxies()
        )
        assertEquals("alice", routes.find(Proxy.Type.HTTP, active.host, active.port)?.username)
        assertEquals("b-pass", routes.find(Proxy.Type.HTTP, "B.EXAMPLE.ORG", http.port)?.password)
        assertEquals("c-pass", routes.find(Proxy.Type.SOCKS, socks.host, socks.port)?.password)
        assertNull(routes.find(Proxy.Type.HTTP, socks.host, socks.port))
        assertNull(routes.find(Proxy.Type.SOCKS, socks.host, 8080))
        assertNull(routes.find(Proxy.Type.HTTP, "unlisted.example.org", 8080))
        assertTrue(routes.proxies().none { it == Proxy.NO_PROXY })
    }

    @Test
    fun ambiguousAddressesAndMissingAlternativePasswordsAreExcluded() {
        val active = SavedProxyEndpoint.new("A", SavedProxyEndpoint.Protocol.HTTP, "a.example.org", 8080)
        val same = SavedProxyEndpoint.new("Same", SavedProxyEndpoint.Protocol.SOCKS5, active.host, active.port)
        val first = SavedProxyEndpoint.new("B", SavedProxyEndpoint.Protocol.HTTP, "b.example.org", 8080, "bob")
        val duplicate = SavedProxyEndpoint.new("Duplicate", SavedProxyEndpoint.Protocol.SOCKS5, first.host, first.port)
        val missing = SavedProxyEndpoint.new("Missing", SavedProxyEndpoint.Protocol.HTTP, "c.example.org", 8080, "carol")
        val valid = SavedProxyEndpoint.new("D", SavedProxyEndpoint.Protocol.HTTP, "d.example.org", 8080)
        val all = listOf(active, same, first, duplicate, missing, valid)
        val routes = SavedProxyActivation.resolveRoutes(active.id, true, { all }) { null }
        assertEquals(listOf(valid.host), routes.alternatives.map { it.host })
        assertNull(routes.find(Proxy.Type.SOCKS, active.host, active.port))
        assertNull(routes.find(Proxy.Type.HTTP, first.host, first.port))
        assertNull(routes.find(Proxy.Type.HTTP, missing.host, missing.port))
    }

    @Test
    fun disabledFailoverAndStaleSelectionNeverExposeAlternativeCredentials() {
        val active = SavedProxyEndpoint.new("A", SavedProxyEndpoint.Protocol.HTTP, "a.example.org", 8080, "alice")
        val other = SavedProxyEndpoint.new("B", SavedProxyEndpoint.Protocol.HTTP, "b.example.org", 8080, "bob")
        val all = listOf(active, other)
        val requested = mutableListOf<String>()
        val primary = SavedProxyActivation.resolveRoutes(active.id, false, { all }) {
            requested.add(it)
            "fixture"
        }
        assertEquals(listOf(active.id), requested)
        assertTrue(primary.alternatives.isEmpty())
        assertNull(primary.find(Proxy.Type.HTTP, other.host, other.port))
        val stale = SavedProxyActivation.resolveRoutes("missing", true, { all }) { error("Unexpected lookup") }
        assertEquals("127.0.0.1", stale.host)
        assertEquals(1, stale.port)
        assertTrue(stale.alternatives.isEmpty())
    }
}
