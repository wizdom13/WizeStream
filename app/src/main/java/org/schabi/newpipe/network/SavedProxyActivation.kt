/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import android.content.Context
import java.net.Proxy

/** Device-local active selection; never overwrite the legacy preferences or credential slot. */
internal object SavedProxyActivation {
    private const val PREFERENCES = "saved_proxy_activation"
    private const val KEY = "endpoint_id"

    internal class Route(
        val type: Proxy.Type,
        val host: String,
        val port: Int,
        val username: String,
        val password: String?
    )

    fun selectedId(context: Context): String? = context.applicationContext
        .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY, null)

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
    fun select(context: Context, id: String?): Boolean {
        val app = context.applicationContext
        if (id != null && SavedProxyEndpointStore(app).read().none { it.id == id }) return false
        val editor = app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
        if (id == null) editor.remove(KEY) else editor.putString(KEY, id)
        val saved = editor.commit()
        AppProxySelector.refreshInstalled()
        return saved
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
