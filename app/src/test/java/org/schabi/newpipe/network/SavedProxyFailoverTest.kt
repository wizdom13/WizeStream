/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import java.net.InetSocketAddress
import java.net.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedProxyFailoverTest {
    @Test
    fun onlyDistinctUnauthenticatedAlternativesAreEligible() {
        val active = SavedProxyEndpoint.new("A", SavedProxyEndpoint.Protocol.HTTP, "a.example.org", 8080)
        val duplicate = SavedProxyEndpoint.new("Duplicate", SavedProxyEndpoint.Protocol.SOCKS5, active.host, active.port)
        val authenticated = SavedProxyEndpoint.new("B", SavedProxyEndpoint.Protocol.HTTP, "b.example.org", 8080, "user")
        val alternative = SavedProxyEndpoint.new("C", SavedProxyEndpoint.Protocol.SOCKS5, "c.example.org", 1080)
        val routes = SavedProxyActivation.eligibleAlternatives(active.id, active.host, active.port, listOf(active, duplicate, authenticated, alternative))
        assertEquals(listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved(alternative.host, alternative.port))), routes)
        assertTrue(routes.none { it == Proxy.NO_PROXY })
    }

    @Test
    fun staleOrAuthenticatedActiveSelectionHasNoAlternatives() {
        val active = SavedProxyEndpoint.new("A", SavedProxyEndpoint.Protocol.HTTP, "a.example.org", 8080, "user")
        val other = SavedProxyEndpoint.new("B", SavedProxyEndpoint.Protocol.HTTP, "b.example.org", 8080)
        val endpoints = listOf(active, other)
        assertTrue(SavedProxyActivation.eligibleAlternatives(active.id, active.host, active.port, endpoints).isEmpty())
        assertTrue(SavedProxyActivation.eligibleAlternatives(other.id, active.host, active.port, endpoints).isEmpty())
        assertTrue(SavedProxyActivation.eligibleAlternatives("missing", active.host, active.port, endpoints).isEmpty())
    }
}
