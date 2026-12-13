/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSyncListenerStartGateTest {
    @Test
    fun pendingStartCoalescesDuplicatesUntilItsWorkerCompletes() {
        val gate = DeviceSyncListenerStartGate()
        val first = checkNotNull(gate.schedule())
        assertNull(gate.schedule())
        gate.complete(first)
        // A posted failure can still be handled until a newer start is scheduled.
        assertTrue(gate.isCurrent(first))
        val second = checkNotNull(gate.schedule())
        assertFalse(gate.isCurrent(first))
        assertTrue(gate.isCurrent(second))
        assertNull(gate.schedule())
    }

    @Test
    fun stoppingRetiresQueuedStartWithoutBlockingLaterExplicitStart() {
        val gate = DeviceSyncListenerStartGate()
        val first = checkNotNull(gate.schedule())
        gate.cancelPending()
        assertFalse(gate.isCurrent(first))

        val next = checkNotNull(gate.schedule())
        gate.complete(first)
        assertTrue(gate.isCurrent(next))
        assertNull(gate.schedule())
    }

    @Test
    fun destroyedServiceRejectsQueuedStartsAndLateCallbacks() {
        val gate = DeviceSyncListenerStartGate()
        val queued = checkNotNull(gate.schedule())
        gate.destroy()
        assertFalse(gate.isCurrent(queued))
        gate.complete(queued)
        gate.cancelPending()
        assertNull(gate.schedule())

        val replacement = DeviceSyncListenerStartGate()
        assertTrue(replacement.isCurrent(checkNotNull(replacement.schedule())))
    }

    @Test
    fun stopRetiresACompletedWorkersPostedFailure() {
        val gate = DeviceSyncListenerStartGate()
        val ticket = checkNotNull(gate.schedule())
        gate.complete(ticket)
        assertTrue(gate.isCurrent(ticket))
        gate.cancelPending()
        assertFalse(gate.isCurrent(ticket))
    }
}
