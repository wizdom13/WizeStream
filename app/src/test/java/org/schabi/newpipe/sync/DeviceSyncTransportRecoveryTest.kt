package org.schabi.newpipe.sync

import java.io.IOException
import java.net.SocketException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSyncTransportRecoveryTest {
    private val peer = TrustedPeer("peer", "key", "private name", listOf("private address"), 0L)

    @Test
    fun optInTraceSeparatesInitialFailureDiscoveryAndRetry() {
        var now = 0L
        var requests = 0
        val attempt = DeviceSyncTransportRecovery.run(
            peer,
            refreshPeer = {
                now += 25
                null
            },
            clock = { now }
        ) {
            requests++
            now += 100
            if (requests == 1) {
                throw IllegalStateException("private payload", java.nio.channels.ClosedChannelException())
            }
            "ok"
        }
        assertEquals("ok", attempt.result.getOrThrow())
        assertEquals(
            "Initial request: channel closed (100 ms); Peer discovery: no result (25 ms); " +
                "Retry request: succeeded (100 ms)",
            attempt.transportTrace
        )
        assertTrue(attempt.retried)
        assertFalse(attempt.rediscovered)
    }

    @Test
    fun traceIsAbsentUnlessEnabledAndCancellationDoesNotRetry() {
        val disabled = DeviceSyncTransportRecovery.run(peer, refreshPeer = { error("Unexpected discovery") }) {
            "ok"
        }
        assertNull(disabled.transportTrace)
        val cancelled = DeviceSyncTransportRecovery.run<String>(
            peer,
            refreshPeer = { error("Unexpected discovery") },
            clock = { 0L }
        ) {
            throw IllegalStateException("private payload", InterruptedException())
        }
        assertEquals("Initial request: cancelled (0 ms)", cancelled.transportTrace)
        assertFalse(cancelled.retried)
    }

    @Test
    fun retriesReportedPeerTransportFailures() {
        listOf(
            "Network is unreachable",
            "No route to host",
            "Software caused connection abort",
            "Connection reset by peer",
            "Broken pipe",
            "Connection refused",
            "Total timeout"
        ).forEach { message ->
            val retriable = DeviceSyncTransportRecovery.shouldRetryTransportFailure(IOException(message))
            assertTrue(message, retriable)
        }
    }

    @Test
    fun inspectsNestedExceptionsAndKnownSocketFailures() {
        val nested = IllegalStateException(
            "Unable to open history stream",
            SocketException("Network is unreachable")
        )
        assertTrue(DeviceSyncTransportRecovery.shouldRetryTransportFailure(nested))
    }

    @Test
    fun doesNotRetryPermanentProtocolOrAuthenticationFailures() {
        assertFalse(DeviceSyncTransportRecovery.shouldRetryTransportFailure(null))
        val protocolFailure = IllegalStateException("Remote peer rejected an incompatible sync protocol")
        assertFalse(DeviceSyncTransportRecovery.shouldRetryTransportFailure(protocolFailure))
        val authenticationFailure = SecurityException("Pairing signature rejected")
        assertFalse(DeviceSyncTransportRecovery.shouldRetryTransportFailure(authenticationFailure))
    }

    @Test
    fun cancellationInsideConnectionErrorDoesNotRetry() {
        val cancelled = IllegalStateException("Could not reach peer", InterruptedException())
        assertFalse(DeviceSyncTransportRecovery.shouldRetryTransportFailure(cancelled))
        val cancelledFuture = IllegalStateException("Could not reach peer", java.util.concurrent.CancellationException())
        assertFalse(DeviceSyncTransportRecovery.shouldRetryTransportFailure(cancelledFuture))
    }
}
