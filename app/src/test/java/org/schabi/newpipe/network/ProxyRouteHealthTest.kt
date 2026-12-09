/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Proxy
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Test

class ProxyRouteHealthTest {
    @Test
    fun failedRouteMovesBehindOtherSavedRoutesUntilCooldownExpires() {
        var time = 0L
        val health = ProxyRouteHealth { time }
        val first = proxy("a.example.org")
        val second = proxy("b.example.org")
        val routes = listOf(first, second)
        health.failed(routes, first.address(), ConnectException("fixture"))
        assertEquals(listOf(second, first), health.order(routes))
        time = 29_999L
        assertEquals(listOf(second, first), health.order(routes))
        time = 30_000L
        assertEquals(routes, health.order(routes))
    }

    @Test
    fun securityErrorsUnknownAddressesAndAllFailedRoutesDoNotInventFallbacks() {
        val health = ProxyRouteHealth { 0L }
        val first = proxy("a.example.org")
        val second = proxy("b.example.org")
        val routes = listOf(first, second)
        health.failed(routes, first.address(), SSLHandshakeException("fixture"))
        health.failed(routes, proxy("unlisted.example.org").address(), ConnectException("fixture"))
        assertEquals(routes, health.order(routes))
        health.failed(routes, first.address(), ConnectException("fixture"))
        health.failed(routes, second.address(), ConnectException("fixture"))
        assertEquals(routes, health.order(routes))
    }

    private fun proxy(host: String): Proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(host, 8080))
}
