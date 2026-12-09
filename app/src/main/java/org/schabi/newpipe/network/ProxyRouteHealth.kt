/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import android.os.SystemClock
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Proxy
import java.net.SocketAddress

/**
 * One configuration generation owns its own short-lived route health. A failure affects future
 * route selection only: never replay a request or switch the route of an open response body.
 */
internal class ProxyRouteHealth(private val now: () -> Long = SystemClock::elapsedRealtime) {
    private val failedAt = mutableMapOf<Proxy, Long>()

    @Synchronized
    fun order(routes: List<Proxy>): List<Proxy> {
        val elapsed = now()
        failedAt.entries.removeAll { elapsed - it.value !in 0 until COOLDOWN_MILLIS }
        return java.util.Collections.unmodifiableList(
            routes.filterNot { it in failedAt } + routes.filter { it in failedAt }
        )
    }

    @Synchronized
    fun failed(routes: List<Proxy>, address: SocketAddress, error: IOException) {
        // TLS, HTTP, cancellation and VPN policy failures must not be treated as proxy outages.
        if (routes.size < 2 || (error !is ConnectException && error !is NoRouteToHostException)) return
        val endpoint = address as? InetSocketAddress ?: return
        val proxy = routes.singleOrNull {
            val candidate = it.address() as? InetSocketAddress
            candidate != null && candidate.hostString.equals(endpoint.hostString, ignoreCase = true) &&
                candidate.port == endpoint.port
        } ?: return
        failedAt[proxy] = now()
    }

    companion object {
        private const val COOLDOWN_MILLIS = 30_000L
    }
}
