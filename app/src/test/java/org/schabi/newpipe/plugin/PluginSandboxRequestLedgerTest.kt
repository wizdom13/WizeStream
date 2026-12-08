/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSandboxRequestLedgerTest {
    private val identity = PluginSandboxBrokerPolicy.Identity("fixture", "digest", "profile", 1)
    private var active: PluginSandboxBrokerPolicy.Identity? = identity
    private var now = 0L
    private val policy = PluginSandboxBrokerPolicy(identity, emptySet(), emptySet(), emptySet()) { active }
    private val ledger = PluginSandboxRequestLedger(1, policy, { now }, timeoutMillis = 100, maxInFlight = 2)

    private fun begin() = requireNotNull(ledger.begin(PluginSandboxWire.SEARCH, "query"))

    private fun response(request: PluginSandboxWire.Request) = PluginSandboxWire.Response(request.generation, request.id, request.operation, emptyList())

    @Test
    fun boundedRequestsUseUniqueIdsAndResponsesAreConsumedOnce() {
        val first = begin()
        val second = begin()
        assertNull(ledger.begin(PluginSandboxWire.SEARCH, "overflow"))
        assertTrue(ledger.accept(response(first)))
        assertFalse(ledger.accept(response(first)))
        val third = begin()
        assertEquals(second.id + 1, third.id)
        assertTrue(ledger.accept(response(second)))
        assertTrue(ledger.accept(response(third)))
    }

    @Test
    fun invalidRequestsAreRejectedBeforeOccupyingSlots() {
        assertThrows(IllegalArgumentException::class.java) {
            ledger.begin(PluginSandboxWire.SEARCH, "x".repeat(513))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ledger.begin(PluginSandboxWire.STREAM, "file:///private")
        }
        assertEquals(1L, begin().id)
        assertEquals(2L, begin().id)
    }

    @Test
    fun mismatchedResponsesDoNotConsumeCurrentRequests() {
        val request = begin()
        assertFalse(ledger.accept(response(request).copy(generation = 2)))
        assertFalse(ledger.accept(response(request).copy(operation = PluginSandboxWire.STREAM)))
        assertFalse(ledger.accept(response(request).copy(id = request.id + 1)))
        assertTrue(ledger.accept(response(request)))
    }

    @Test
    fun timeoutAndCancellationReleaseSlotsWithoutAcceptingLateReplies() {
        val first = begin()
        now = 50
        val second = begin()
        now = 100
        assertFalse(ledger.accept(response(first)))
        val third = begin()
        assertTrue(ledger.cancel(second))
        assertFalse(ledger.cancel(second))
        assertFalse(ledger.accept(response(second)))
        assertTrue(ledger.accept(response(third)))
    }

    @Test
    fun ownershipChangeAndExplicitRetirementArePermanent() {
        val request = begin()
        active = identity.copy(profileId = "other")
        assertFalse(ledger.accept(response(request)))
        active = identity
        assertNull(ledger.begin(PluginSandboxWire.SEARCH, "query"))

        val replacementIdentity = identity.copy(generation = 2)
        active = replacementIdentity
        val replacementPolicy = PluginSandboxBrokerPolicy(replacementIdentity, emptySet(), emptySet(), emptySet()) { active }
        val replacement = PluginSandboxRequestLedger(2, replacementPolicy, { now })
        val pending = requireNotNull(replacement.begin(PluginSandboxWire.SEARCH, "query"))
        replacement.retire()
        assertFalse(replacement.accept(response(pending)))
        assertNull(replacement.begin(PluginSandboxWire.SEARCH, "query"))
    }
}
