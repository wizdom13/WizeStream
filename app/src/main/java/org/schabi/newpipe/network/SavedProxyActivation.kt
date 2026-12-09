/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import android.content.Context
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
        val password: String?
    )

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
    fun alternatives(context: Context, activeHost: String, activePort: Int): List<Proxy> {
        val app = context.applicationContext
        if (!failoverEnabled(app)) return emptyList()
        val id = selectedId(app) ?: return emptyList()
        return try {
            eligibleAlternatives(id, activeHost, activePort, SavedProxyEndpointStore(app).read())
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal fun eligibleAlternatives(
        id: String,
        activeHost: String,
        activePort: Int,
        endpoints: List<SavedProxyEndpoint>
    ): List<Proxy> {
        val active = endpoints.singleOrNull { it.id == id } ?: return emptyList()
        if (active.username.isNotEmpty() || active.host != activeHost || active.port != activePort) return emptyList()
        // Authenticated alternatives need route-specific credentials, not the global authenticator.
        // Never try another identity at the same host and port.
        return endpoints.asSequence()
            .filter { it.id != id && it.username.isEmpty() }
            .filter { it.host != active.host || it.port != active.port }
            .distinctBy { it.host to it.port }
            .map {
                val type = if (it.protocol == SavedProxyEndpoint.Protocol.HTTP) Proxy.Type.HTTP else Proxy.Type.SOCKS
                Proxy(type, java.net.InetSocketAddress.createUnresolved(it.host, it.port))
            }.toList()
    }

    @JvmStatic
    fun read(context: Context): Route? {
        val app = context.applicationContext
        val id = app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY, null)
            ?: return null
        return resolve(id, { SavedProxyEndpointStore(app).read() }) {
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
    ): Route = try {
        val endpoint = endpoints().single { it.id == id }
        Route(
            if (endpoint.protocol == SavedProxyEndpoint.Protocol.HTTP) Proxy.Type.HTTP else Proxy.Type.SOCKS,
            endpoint.host,
            endpoint.port,
            endpoint.username,
            password(endpoint.id)
        )
    } catch (_: Exception) {
        // A stale or unreadable selection must not silently enable direct or legacy routing.
        Route(Proxy.Type.HTTP, "127.0.0.1", 1, "", null)
    }
}
