/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.sync

import io.libp2p.core.crypto.KeyType
import io.libp2p.core.crypto.generateKeyPair
import java.net.ConnectException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PairingDialRecoveryTest {
    private val identity = DeviceIdentity(generateKeyPair(KeyType.ED25519).first)
    private val peerId = identity.peerId.toBase58()
    private val old = "/ip4/192.168.1.10/tcp/48243/p2p/$peerId"
    private val fresh = "/ip4/192.168.1.11/tcp/48243/p2p/$peerId"
    private val invited = TrustedPeer(peerId, "verified key", "device", listOf(old), 0L)

    @Test
    fun retriesOnlyWithNewValidatedAddressesForTheSignedIdentity() {
        val dialled = mutableListOf<TrustedPeer>()
        val other = DeviceIdentity(generateKeyPair(KeyType.ED25519).first).peerId.toBase58()
        val result = PairingDialRecovery.open(invited, {
            assertEquals(peerId, it)
            listOf("/ip4/192.168.1.99/tcp/48243/p2p/$other", fresh)
        }) {
            dialled += it
            if (dialled.size == 1) throw ConnectException("unreachable")
            "stream"
        }
        assertEquals(listOf(invited, invited.copy(addresses = listOf(fresh, old))), dialled)
        assertEquals("stream", result.controller)
        assertEquals(invited.publicKey, result.peer.publicKey)
    }

    @Test
    fun unchangedOrInvalidDiscoveryDoesNotRedial() {
        var dials = 0
        assertThrows(ConnectException::class.java) {
            PairingDialRecovery.open(invited, { listOf(old, "invalid") }) {
                dials++
                throw ConnectException("unreachable")
            }
        }
        assertEquals(1, dials)
    }

    @Test
    fun authenticationFailureNeverDiscoversOrRetries() {
        assertThrows(SecurityException::class.java) {
            PairingDialRecovery.open(invited, { error("Unexpected discovery") }) {
                throw SecurityException("wrong identity")
            }
        }
    }
}
