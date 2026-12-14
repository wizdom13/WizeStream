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
        try {
            val cancelled = DeviceSyncTransportRecovery.run<String>(
                peer,
                refreshPeer = { error("Unexpected discovery") },
                clock = { 0L }
            ) {
                throw IllegalStateException("private payload", InterruptedException())
            }
            assertEquals("Initial request: cancelled (0 ms)", cancelled.transportTrace)
            assertFalse(cancelled.retried)
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun interruptedSuccessfulRequestIsRetiredWithoutDiscovery() {
        var calls = 0
        try {
            val attempt = DeviceSyncTransportRecovery.run(
                peer,
                refreshPeer = { error("Unexpected discovery") },
                clock = { 0L }
            ) {
                calls++
                Thread.currentThread().interrupt()
                "retired result"
            }
            assertEquals(1, calls)
            assertFalse(attempt.retried)
            assertTrue(attempt.result.exceptionOrNull() is InterruptedException)
            assertTrue(Thread.currentThread().isInterrupted)
            assertEquals("Initial request: cancelled (0 ms)", attempt.transportTrace)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun interruptedSuccessfulRetryDoesNotPublishItsResult() {
        var calls = 0
        try {
            val attempt = DeviceSyncTransportRecovery.run(
                peer,
                refreshPeer = { null },
                clock = { 0L }
            ) {
                if (++calls == 1) throw java.nio.channels.ClosedChannelException()
                Thread.currentThread().interrupt()
                "retired result"
            }
            assertEquals(2, calls)
            assertTrue(attempt.retried)
            assertTrue(attempt.result.exceptionOrNull() is InterruptedException)
            assertTrue(Thread.currentThread().isInterrupted)
            assertTrue(attempt.transportTrace.orEmpty().endsWith("Retry request: cancelled (0 ms)"))
        } finally {
            Thread.interrupted()
        }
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
    fun securityFailuresInsideTransportWrappersNeverTriggerDiscovery() {
        val failure = IllegalStateException("Could not reach peer", SecurityException("Wrong key"))
        val attempt = DeviceSyncTransportRecovery.run<String>(
            peer,
            refreshPeer = { error("Unexpected discovery") },
            clock = { 0L }
        ) { throw failure }
        assertFalse(DeviceSyncTransportRecovery.shouldRetryTransportFailure(failure))
        assertEquals(failure, attempt.result.exceptionOrNull())
        assertEquals("Initial request: security check failed (0 ms)", attempt.transportTrace)
        assertFalse(attempt.retried)
    }

    @Test
    fun missingAddressCanRecoverThroughRediscovery() {
        val missing = peer.copy(addresses = emptyList())
        val dialled = mutableListOf<TrustedPeer>()
        val result = DeviceSyncTransportRecovery.run(missing, refreshPeer = { peer }) {
            dialled += it
            if (it.addresses.isEmpty()) throw TrustedPeerAddressUnavailableException()
            "ok"
        }
        assertEquals(listOf(missing, peer), dialled)
        assertTrue(result.rediscovered)
        assertEquals("ok", result.result.getOrThrow())
    }

    @Test
    fun rediscoveryCannotChangeThePairedIdentityOrRetryAfterSecurityFailure() {
        val alternatives: List<(TrustedPeer) -> TrustedPeer?> = listOf(
            { it.copy(peerId = "different") },
            { it.copy(publicKey = "different") },
            { throw SecurityException("Invalid discovery identity") }
        )
        alternatives.forEach { refresh ->
            var requests = 0
            val attempt = DeviceSyncTransportRecovery.run<String>(peer, refreshPeer = refresh) {
                requests++
                throw java.nio.channels.ClosedChannelException()
            }
            assertEquals(1, requests)
            assertEquals(peer, attempt.peer)
            assertFalse(attempt.retried)
            assertTrue(attempt.result.exceptionOrNull() is SecurityException)
        }
    }

    @Test
    fun cancellationInsideConnectionErrorDoesNotRetry() {
        val cancelled = IllegalStateException("Could not reach peer", InterruptedException())
        assertFalse(DeviceSyncTransportRecovery.shouldRetryTransportFailure(cancelled))
        val cancelledFuture = IllegalStateException("Could not reach peer", java.util.concurrent.CancellationException())
        assertFalse(DeviceSyncTransportRecovery.shouldRetryTransportFailure(cancelledFuture))
    }

    @Test
    fun cancellationDuringRediscoveryDoesNotDialSavedAddresses() {
        var requests = 0
        val cancellation = IllegalStateException(
            "discovery cancelled",
            java.util.concurrent.CancellationException()
        )
        val attempt = DeviceSyncTransportRecovery.run<String>(
            peer,
            refreshPeer = { throw cancellation },
            clock = { 0L }
        ) {
            requests++
            throw java.nio.channels.ClosedChannelException()
        }
        assertEquals(1, requests)
        assertEquals(cancellation, attempt.result.exceptionOrNull())
        assertFalse(attempt.retried)
        assertFalse(attempt.rediscovered)
        assertEquals(
            "Initial request: channel closed (0 ms); Peer discovery: cancelled (0 ms)",
            attempt.transportTrace
        )
    }

    @Test
    fun interruptedRediscoveryRestoresInterruptStatusAndDoesNotRetry() {
        var requests = 0
        try {
            val attempt = DeviceSyncTransportRecovery.run<String>(
                peer,
                refreshPeer = { throw InterruptedException() }
            ) {
                requests++
                throw java.nio.channels.ClosedChannelException()
            }
            assertEquals(1, requests)
            assertTrue(attempt.result.exceptionOrNull() is InterruptedException)
            assertTrue(Thread.currentThread().isInterrupted)
            assertFalse(attempt.retried)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun successfulRediscoveryCarriesUpdatedAddressesToTheNextStage() {
        val refreshed = peer.copy(addresses = listOf("new address"))
        val dialled = mutableListOf<TrustedPeer>()
        val attempt = DeviceSyncTransportRecovery.run(peer, refreshPeer = { refreshed }) { candidate ->
            dialled += candidate
            if (candidate == peer) throw java.nio.channels.ClosedChannelException()
            "diagnostics"
        }
        assertEquals(listOf(peer, refreshed), dialled)
        assertEquals(refreshed, attempt.peer)
        assertTrue(attempt.rediscovered)
        assertEquals("diagnostics", attempt.result.getOrThrow())
    }

    @Test
    fun alreadyInterruptedStageDoesNotDialOrDiscover() {
        try {
            Thread.currentThread().interrupt()
            var requests = 0
            val attempt = DeviceSyncTransportRecovery.run<String>(peer, refreshPeer = { error("Unexpected discovery") }) {
                requests++
                "unexpected"
            }
            assertEquals(0, requests)
            assertTrue(attempt.result.exceptionOrNull() is InterruptedException)
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun cancelledStageAbortsTheRemainingSynchronizationInsteadOfContinuing() {
        val cancellation = IllegalStateException("wrapped", java.util.concurrent.CancellationException())
        org.junit.Assert.assertThrows(java.util.concurrent.CancellationException::class.java) {
            DeviceSyncTransportRecovery.requireActive(cancellation)
        }
        try {
            org.junit.Assert.assertThrows(InterruptedException::class.java) {
                DeviceSyncTransportRecovery.requireActive(IllegalStateException("wrapped", InterruptedException()))
            }
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
        DeviceSyncTransportRecovery.requireActive(IOException("ordinary failure"))
    }

    @Test
    fun ordinaryDiscoveryFailureStillRetriesSavedAddresses() {
        var requests = 0
        val attempt = DeviceSyncTransportRecovery.run(
            peer,
            refreshPeer = { throw IOException("discovery unavailable") }
        ) {
            if (++requests == 1) throw java.nio.channels.ClosedChannelException()
            "ok"
        }
        assertEquals(2, requests)
        assertEquals("ok", attempt.result.getOrThrow())
        assertTrue(attempt.retried)
        assertFalse(attempt.rediscovered)
    }
}
