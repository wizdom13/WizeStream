/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import java.util.UUID

/** Only stable internal endpoint IDs may select a credential file or Keystore alias. */
internal class ProxyCredentialSlot private constructor(val fileName: String, val keyAlias: String) {
    companion object {
        @JvmStatic
        fun forEndpoint(endpointId: String?): ProxyCredentialSlot {
            // Null selects the existing slot, preserving the active legacy configuration.
            val suffix = if (endpointId == null) {
                ""
            } else {
                require(endpointId.length == 36 && UUID.fromString(endpointId).toString() == endpointId) {
                    "Invalid proxy endpoint identity"
                }
                "_$endpointId"
            }
            return ProxyCredentialSlot("proxy_password_v1$suffix", "wizestream_proxy_password_v1$suffix")
        }
    }
}
