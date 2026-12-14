/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.sync

import java.io.IOException
import java.security.GeneralSecurityException
import javax.net.ssl.SSLPeerUnverifiedException

/** A paired identity is known, but it has no address to dial until rediscovery. */
internal class TrustedPeerAddressUnavailableException : IOException("No saved network address")

internal class DeviceSyncTransportAttempt<T>(
    val peer: TrustedPeer,
    val result: Result<T>,
    val retried: Boolean,
    val rediscovered: Boolean,
    val transportTrace: String? = null
) {
    val retryDiagnostic: String?
        get() = when {
            !retried -> null

            result.isFailure &&
                DeviceSyncTransportRecovery.shouldRetryTransportFailure(
                    result.exceptionOrNull()
                ) -> {
                if (rediscovered) {
                    "Peer rediscovered; synchronization still timed out or lost its connection"
                } else {
                    "Synchronization still timed out or lost its connection after discovery and retry"
                }
            }

            rediscovered -> "Connection lost; rediscovered peer and retried once"

            else -> "Connection lost; retried once using saved peer addresses"
        }
}

internal object DeviceSyncTransportRecovery {
    fun <T> run(
        peer: TrustedPeer,
        refreshPeer: (TrustedPeer) -> TrustedPeer?,
        clock: (() -> Long)? = null,
        operation: (TrustedPeer) -> T
    ): DeviceSyncTransportAttempt<T> {
        val trace = mutableListOf<String>()
        fun <V> step(label: String, action: () -> V): Result<V> {
            val start = clock?.invoke()
            val outcome = runCatching {
                val value = action()
                // A transport can return normally after its caller is interrupted.
                // Such a result is retired, not a successful synchronization.
                requireActive()
                value
            }
            if (causes(outcome.exceptionOrNull()).any { it is InterruptedException }) {
                Thread.currentThread().interrupt()
            }
            if (start != null && clock != null) {
                val status = if (outcome.isSuccess && outcome.getOrNull() == null) {
                    "no result"
                } else {
                    outcomeLabel(outcome.exceptionOrNull())
                }
                trace.add(describeStep(label, status, clock() - start))
            }
            return outcome
        }

        var activePeer = peer
        var result = step("Initial request") {
            requireActive()
            operation(activePeer)
        }

        if (!shouldRetryTransportFailure(result.exceptionOrNull())) {
            return DeviceSyncTransportAttempt(
                peer = activePeer,
                result = result,
                retried = false,
                rediscovered = false,
                transportTrace = trace.joinToString("; ").takeIf(String::isNotEmpty)
            )
        }

        val discovery = step("Peer discovery") {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            refreshPeer(activePeer)?.also { refreshed ->
                if (refreshed.peerId != activePeer.peerId || refreshed.publicKey != activePeer.publicKey) {
                    throw SecurityException("Rediscovery returned a different paired identity")
                }
            }
        }
        val discoveryError = discovery.exceptionOrNull()
        // Rediscovery can be interrupted while waiting for mDNS or subnet probes.
        // A cancelled lookup is not an empty lookup: do not dial saved addresses.
        if (isCancellation(discoveryError) || Thread.currentThread().isInterrupted) {
            val failure = discoveryError?.takeIf(::isCancellation) ?: InterruptedException()
            if (causes(failure).any { it is InterruptedException }) {
                Thread.currentThread().interrupt()
            }
            return DeviceSyncTransportAttempt(
                peer = activePeer,
                result = Result.failure(failure),
                retried = false,
                rediscovered = false,
                transportTrace = trace.joinToString("; ").takeIf(String::isNotEmpty)
            )
        }
        if (isSecurityFailure(discoveryError)) {
            return DeviceSyncTransportAttempt(
                peer = activePeer,
                result = Result.failure(requireNotNull(discoveryError)),
                retried = false,
                rediscovered = false,
                transportTrace = trace.joinToString("; ").takeIf(String::isNotEmpty)
            )
        }
        val refreshedPeer = discovery.getOrNull()
        if (refreshedPeer != null) {
            activePeer = refreshedPeer
        }

        result = step("Retry request") {
            requireActive()
            operation(activePeer)
        }
        return DeviceSyncTransportAttempt(
            peer = activePeer,
            result = result,
            retried = true,
            rediscovered = refreshedPeer != null,
            transportTrace = trace.joinToString("; ").takeIf(String::isNotEmpty)
        )
    }

    // Fixed diagnostic labels only: never include exception messages, peer details or payloads.
    fun outcomeLabel(error: Throwable?): String {
        if (error == null) return "succeeded"
        val causes = causes(error).toList()
        return when {
            isCancellation(error) -> "cancelled"

            isSecurityFailure(error) -> "security check failed"

            causes.any { it is TrustedPeerAddressUnavailableException } -> "address unavailable"

            causes.any { it is java.nio.channels.ClosedChannelException } -> "channel closed"

            causes.any {
                it is java.util.concurrent.TimeoutException || it is java.net.SocketTimeoutException
            } -> "timed out"

            shouldRetryTransportFailure(error) -> "transport failure"

            else -> "failed"
        }
    }

    fun describeStep(label: String, status: String, elapsedMillis: Long): String = "$label: $status (${elapsedMillis.coerceAtLeast(0)} ms)"

    fun shouldRetryTransportFailure(error: Throwable?): Boolean {
        if (error == null) {
            return false
        }

        // An interrupted/cancelled sync is not a disconnected peer. Never dial again for it,
        // even when a protocol wraps the cancellation in a generic connection error.
        if (isCancellation(error) || isSecurityFailure(error)) {
            return false
        }
        return causes(error).any { cause ->
            cause is TrustedPeerAddressUnavailableException ||
                cause is java.net.ConnectException ||
                cause is java.net.NoRouteToHostException ||
                cause is java.net.SocketTimeoutException ||
                cause.javaClass.name in TRANSIENT_EXCEPTION_CLASSES ||
                cause.message.isTransientTransportMessage()
        }
    }

    /** Abort an entire synchronization, not just the current category, on cancellation. */
    fun requireActive(error: Throwable? = null) {
        if (causes(error).any { it is InterruptedException }) {
            Thread.currentThread().interrupt()
            throw InterruptedException("Device synchronization interrupted")
        }
        if (Thread.currentThread().isInterrupted) {
            throw InterruptedException("Device synchronization interrupted")
        }
        if (isCancellation(error)) {
            throw java.util.concurrent.CancellationException("Device synchronization cancelled")
        }
    }

    internal fun isCancellation(error: Throwable?): Boolean = causes(error).any {
        it is InterruptedException || it is java.util.concurrent.CancellationException
    }

    internal fun isSecurityFailure(error: Throwable?): Boolean = causes(error).any {
        it is SecurityException || it is GeneralSecurityException || it is SSLPeerUnverifiedException
    }

    private fun causes(error: Throwable?): Sequence<Throwable> = generateSequence(error) { it.cause }.take(MAX_CAUSE_DEPTH)

    private fun String?.isTransientTransportMessage(): Boolean {
        val message = this?.lowercase() ?: return false
        return message.startsWith("could not reach ") ||
            "connection closed" in message ||
            "channel closed" in message ||
            "closedchannelexception" in message ||
            "total timeout" in message ||
            "network is unreachable" in message ||
            "no route to host" in message ||
            "software caused connection abort" in message ||
            "connection reset" in message ||
            "broken pipe" in message ||
            "connection refused" in message
    }

    private const val MAX_CAUSE_DEPTH = 8

    private val TRANSIENT_EXCEPTION_CLASSES = setOf(
        "java.nio.channels.ClosedChannelException",
        "java.util.concurrent.TimeoutException",
        "io.libp2p.core.ConnectionClosedException",
        "io.libp2p.etc.util.netty.TotalTimeoutException"
    )
}
