/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import java.util.UUID
import okhttp3.HttpUrl

/** A saved endpoint owns a stable credential slot; passwords never enter this metadata. */
internal class SavedProxyEndpoint private constructor(
    val id: String,
    val name: String,
    val protocol: Protocol,
    val host: String,
    val port: Int,
    val username: String
) {
    enum class Protocol { HTTP, SOCKS5 }

    fun renamed(name: String): SavedProxyEndpoint = create(id, name, protocol, host, port, username)

    companion object {
        fun new(name: String, protocol: Protocol, host: String, port: Int, username: String = ""): SavedProxyEndpoint {
            return create(UUID.randomUUID().toString(), name, protocol, host, port, username)
        }

        fun create(id: String, name: String, protocol: Protocol, host: String, port: Int, username: String): SavedProxyEndpoint {
            ProxyCredentialSlot.forEndpoint(id)
            val label = name.trim()
            val address = host.trim()
            require(label.isNotEmpty() && label.length <= 80 && label.none(Char::isISOControl))
            require(address.isNotEmpty() && address.length <= 255 && address.none { it.isWhitespace() || it.isISOControl() })
            require(port in 1..65_535)
            require(username.length <= 256 && username.none(Char::isISOControl))
            // Parse a host only, never a complete URL, user info, path, or query.
            val normalized = HttpUrl.Builder().scheme("https").host(address).port(port).build().host
            return SavedProxyEndpoint(id, label, protocol, normalized, port, username)
        }
    }
}
