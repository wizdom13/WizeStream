/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import android.content.Context
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R

/** Explicit reachability check of the selected endpoint; never relax the app's VPN policy. */
internal object ActiveProxyDiagnostics {
    sealed interface Result {
        data object NotConfigured : Result
        data object SocksIncompatibleWithRequiredVpn : Result
        data class Measured(val latency: SavedProxyLatency.Result) : Result
    }

    fun measure(context: Context): Result {
        val app = context.applicationContext
        val selected = SavedProxyActivation.selectedId(app)
        val endpoint = if (selected != null) {
            // A missing saved endpoint must not fall back to the manual configuration.
            SavedProxyEndpointStore(app).read().singleOrNull { it.id == selected }
        } else {
            val prefs = PreferenceManager.getDefaultSharedPreferences(app)
            val mode = prefs.getString(app.getString(R.string.proxy_mode_key), null)
            val protocol = when (mode) {
                app.getString(R.string.proxy_mode_http_value) -> SavedProxyEndpoint.Protocol.HTTP
                app.getString(R.string.proxy_mode_socks_value) -> SavedProxyEndpoint.Protocol.SOCKS5
                else -> null
            }
            val host = prefs.getString(app.getString(R.string.proxy_host_key), "").orEmpty()
            val port = prefs.getString(app.getString(R.string.proxy_port_key), "8080")?.toIntOrNull()
            if (protocol == null || port == null) {
                null
            } else {
                runCatching { SavedProxyEndpoint.new("Manual proxy", protocol, host, port) }.getOrNull()
            }
        }
        return measure(endpoint, VpnNetworkPolicy.isRequired(), SavedProxyLatency::measureActive)
    }

    internal fun measure(
        endpoint: SavedProxyEndpoint?,
        requireVpn: Boolean,
        probe: (SavedProxyEndpoint) -> SavedProxyLatency.Result
    ): Result = when {
        endpoint == null -> Result.NotConfigured
        requireVpn && endpoint.protocol == SavedProxyEndpoint.Protocol.SOCKS5 -> Result.SocksIncompatibleWithRequiredVpn
        else -> Result.Measured(probe(endpoint))
    }
}
