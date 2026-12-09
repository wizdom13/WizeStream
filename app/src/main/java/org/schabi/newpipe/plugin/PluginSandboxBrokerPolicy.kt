/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import java.net.URI
import java.util.Locale

/** Host-owned admission policy for one verified plugin, profile and runtime generation. */
internal class PluginSandboxBrokerPolicy(
    private val identity: Identity,
    declaredPreferenceKeys: Set<String>,
    approvedPreferenceKeys: Set<String>,
    approvedOrigins: Set<String>,
    private val currentIdentity: () -> Identity?
) {
    data class Identity(val pluginId: String, val packageDigest: String, val profileId: String, val generation: Long)

    private val preferenceKeys = declaredPreferenceKeys.intersect(approvedPreferenceKeys)
    private val origins = approvedOrigins.mapNotNull(::canonicalOrigin).toSet()

    private var revoked = false

    @Synchronized
    fun revoke() {
        revoked = true
    }

    @Synchronized
    fun allowsPreference(key: String): Boolean = current() && key in preferenceKeys

    /** The transport still has to enforce DNS, proxy, VPN, body and redirect restrictions. */
    @Synchronized
    fun allowsNetwork(method: String, url: String): Boolean {
        if (!current() || method !in setOf("GET", "HEAD")) return false
        val uri = parseHttps(url) ?: return false
        return uri.rawFragment == null && originOf(uri) in origins
    }

    @Synchronized
    fun allowsResponse(generation: Long): Boolean = current() && generation == identity.generation

    private fun current(): Boolean {
        if (!revoked && runCatching(currentIdentity).getOrNull() != identity) revoked = true
        return !revoked
    }

    companion object {
        private fun originOf(uri: URI): String = "https://${uri.host.lowercase(Locale.ROOT)}:443"

        internal fun canonicalOrigin(value: String): String? = parseHttps(value)?.takeIf {
            it.rawPath.orEmpty() in setOf("", "/") && it.rawQuery == null && it.rawFragment == null
        }?.let(::originOf)

        internal fun requestOrigin(value: String): String? = parseHttps(value)?.takeIf {
            it.rawFragment == null
        }?.let(::originOf)

        val DNS_LABEL = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
        val NONPUBLIC_SUFFIXES = setOf("localhost", "local", "internal", "lan", "home.arpa")

        /** Initial admission requires exact HTTPS DNS origins, not IP literals or local names. */
        fun parseHttps(value: String): URI? {
            if (value.length !in 1..8192 || value.any(Char::isISOControl)) return null
            return runCatching {
                val uri = URI(value)
                val host = uri.host?.lowercase(Locale.ROOT) ?: return@runCatching null
                val labels = host.split('.')
                if (uri.scheme != "https" || uri.rawUserInfo != null ||
                    uri.port != -1 && uri.port != 443 ||
                    labels.size < 2 || labels.any { !DNS_LABEL.matches(it) } ||
                    labels.last().none { it in 'a'..'z' } ||
                    NONPUBLIC_SUFFIXES.any { host == it || host.endsWith(".$it") }
                ) {
                    null
                } else {
                    uri
                }
            }.getOrNull()
        }
    }
}
