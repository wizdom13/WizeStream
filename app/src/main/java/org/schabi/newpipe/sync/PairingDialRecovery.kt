/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.sync

/** Retry only opening the authenticated stream, before the single-use pairing token is sent. */
internal object PairingDialRecovery {
    data class Connection<T>(val peer: TrustedPeer, val controller: T)

    fun <T> open(invitedPeer: TrustedPeer, discover: (String) -> List<String>, dial: (TrustedPeer) -> T): Connection<T> {
        DeviceSyncTransportRecovery.requireActive()
        val firstFailure = try {
            return Connection(invitedPeer, dial(invitedPeer))
        } catch (error: Exception) {
            DeviceSyncTransportRecovery.requireActive(error)
            if (!DeviceSyncTransportRecovery.shouldRetryTransportFailure(error)) throw error
            error
        }

        val discovered = try {
            discover(invitedPeer.peerId)
        } catch (error: Exception) {
            DeviceSyncTransportRecovery.requireActive(error)
            if (DeviceSyncTransportRecovery.isSecurityFailure(error)) throw error
            throw firstFailure
        }
        DeviceSyncTransportRecovery.requireActive()
        val addresses = mergeTrustedPeerAddresses(invitedPeer.peerId, discovered, invitedPeer.addresses)
        if (addresses.none { it !in invitedPeer.addresses }) throw firstFailure
        val refreshed = invitedPeer.copy(addresses = addresses)
        // The dial still authenticates exactly the PeerID derived from the signed invitation.
        return Connection(refreshed, dial(refreshed))
    }
}
