package org.schabi.newpipe.sync

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DeviceSyncStartupStateTest {
    @Test
    fun unreadableSecureStateDisablesStartupWithoutDeletingIt() {
        val failure = PairingException("Could not decrypt the secure synchronization state")
        var observed: PairingException? = null

        val hasTrustedPeers = DeviceSyncManager.hasTrustedPeersSafely(
            readTrustedPeers = { throw failure },
            onUnreadableState = { observed = it }
        )

        assertFalse(hasTrustedPeers)
        assertSame(failure, observed)
    }

    @Test
    fun readableSecureStateKeepsItsTrustedPeerResult() {
        assertTrue(DeviceSyncManager.hasTrustedPeersSafely({ true }))
        assertFalse(DeviceSyncManager.hasTrustedPeersSafely({ false }))
    }
}
