/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import android.content.Context
import java.net.InetSocketAddress
import java.net.Proxy

/** Device-local active selection; never overwrite the legacy preferences or credential slot. */
internal object SavedProxyActivation {
    private const val PREFERENCES = "saved_proxy_activation"
    private const val KEY = "endpoint_id"
    private const val FAILOVER = "failover_unauthenticated"

    internal class Route(
        val type: Proxy.Type,
        val host: String,
        val port: Int,
        val username: String,
        val password: String?,
        val alternatives: List<Route> = emptyList()
    ) {
        private fun toProxy(): Proxy = Proxy(type, InetSocketAddress.createUnresolved(host, port))

        fun proxies(): List<Proxy> = java.util.Collections.unmodifiableList(
            listOf(toProxy()) + alternatives.map { it.toProxy() }
        )

        /** A request must match the actual transport and address, never a username alone. */
        fun find(type: Proxy.Type, host: String?, port: Int): Route? = (sequenceOf(this) + alternatives.asSequence()).singleOrNull {
            it.type == type && it.host.equals(host, ignoreCase = true) && it.port == port
        }
    }

    fun selectedId(context: Context): String? = context.applicationContext
        .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY, null)

    fun failoverEnabled(context: Context): Boolean = context.applicationContext
        .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(FAILOVER, false)

    fun setFailover(context: Context, enabled: Boolean): Boolean {
        val saved = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit().putBoolean(FAILOVER, enabled).commit()
        AppProxySelector.refreshInstalled()
        return saved
    }

    @JvmStatic
    fun read(context: Context): Route? {
        val app = context.applicationContext
        val id = selectedId(app) ?: return null
        return resolveRoutes(id, failoverEnabled(app), { SavedProxyEndpointStore(app).read() }) {
            ProxyCredentialStore(app, it).readPassword()
        }
    }

    /** Null explicitly returns to legacy routing. Call from a background thread. */
    @Synchronized
    fun select(context: Context, id: String?): Boolean {
        val app = context.applicationContext
        if (id != null && SavedProxyEndpointStore(app).read().none { it.id == id }) return false
        val editor = app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
        if (id == null) editor.remove(KEY) else editor.putString(KEY, id)
        val saved = editor.commit()
        AppProxySelector.refreshInstalled()
        return saved
    }

    /** Edit only an inactive endpoint so the active route is never changed implicitly. */
    @Synchronized
    fun editInactive(
        context: Context,
        id: String,
        protocol: SavedProxyEndpoint.Protocol,
        host: String,
        port: Int,
        username: String
    ): Boolean {
        val app = context.applicationContext
        if (selectedId(app) == id) return false
        val replacement = SavedProxyEndpointStore(app).replaceConnection(id, protocol, host, port, username)
            ?: return false
        if (replacement.id == id) return true
        // The replacement is already committed under a new ID. Even if cleanup fails,
        // no route can acquire the old credential through the new endpoint.
        return try {
            ProxyCredentialStore(app, id).clearPassword()
        } finally {
            AppProxySelector.refreshInstalled()
        }
    }

    @Synchronized
    fun updatePassword(context: Context, id: String, password: String): Boolean {
        val app = context.applicationContext
        if (SavedProxyEndpointStore(app).read().none { it.id == id }) return false
        val saved = ProxyCredentialStore(app, id).savePassword(password)
        if (saved) AppProxySelector.refreshInstalled()
        return saved
    }

    @Synchronized
    fun removeInactive(context: Context, id: String): Boolean {
        val app = context.applicationContext
        if (selectedId(app) == id) return false
        val store = SavedProxyEndpointStore(app)
        if (store.read().none { it.id == id }) return false
        if (!ProxyCredentialStore(app, id).clearPassword()) return false
        val removed = store.remove(id)
        if (removed) AppProxySelector.refreshInstalled()
        return removed
    }

    internal fun resolve(
        id: String,
        endpoints: () -> List<SavedProxyEndpoint>,
        password: (String) -> String?
    ): Route = resolveRoutes(id, false, endpoints, password)

    internal fun resolveRoutes(
        id: String,
        failover: Boolean,
        endpoints: () -> List<SavedProxyEndpoint>,
        password: (String) -> String?
    ): Route = try {
        val all = endpoints()
        val active = all.single { it.id == id }
        val alternatives = if (failover) {
            // A shared address with multiple identities is ambiguous for JVM authenticators.
            // Never choose between such alternatives or substitute one for the active endpoint.
            all.groupBy { it.host to it.port }.values.asSequence()
                .filter { it.size == 1 }
                .map { it.single() }
                .filter { it.id != id && (it.host != active.host || it.port != active.port) }
                .mapNotNull { endpoint ->
                    val route = routeFor(endpoint, password)
                    route.takeIf { it.username.isBlank() || it.password != null }
                }.toList()
        } else {
            emptyList()
        }
        routeFor(active, password, alternatives)
    } catch (_: Exception) {
        // A stale or unreadable selection must not silently enable direct or legacy routing.
        Route(Proxy.Type.HTTP, "127.0.0.1", 1, "", null)
    }

    private fun routeFor(
        endpoint: SavedProxyEndpoint,
        password: (String) -> String?,
        alternatives: List<Route> = emptyList()
    ): Route = Route(
        if (endpoint.protocol == SavedProxyEndpoint.Protocol.HTTP) Proxy.Type.HTTP else Proxy.Type.SOCKS,
        endpoint.host,
        endpoint.port,
        endpoint.username,
        password(endpoint.id),
        alternatives
    )
}
