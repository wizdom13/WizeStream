/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasource

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResolvedSourceSlotsTest {
    @Test
    fun largeLogicalQueueRetainsOnlyCurrentPreparationWindow() {
        val slots = ResolvedSourceSlots()
        for (current in 0 until 67_000) {
            val retained = ResolvedSourceSlots.retained(67_000, current, 2)
            retained.forEach { slots.replace(it, true) }
            slots.outside(retained).forEach { slots.replace(it, false) }
            assertTrue(slots.outside(retained).isEmpty())
            assertTrue(slots.outside(emptySet()).size <= 4)
        }
        assertEquals(setOf(66_998, 66_999, 0, 1), slots.outside(emptySet()).toSet())
    }

    @Test
    fun removeMoveAndReplaceMaintainActualSourceIndices() {
        val slots = ResolvedSourceSlots()
        listOf(1, 4, 6).forEach { slots.replace(it, true) }
        slots.move(4, 0)
        assertEquals(setOf(0, 2, 6), slots.outside(emptySet()).toSet())
        slots.remove(1)
        assertEquals(setOf(0, 1, 5), slots.outside(emptySet()).toSet())
        slots.move(0, 5)
        assertEquals(setOf(0, 4, 5), slots.outside(emptySet()).toSet())
        slots.replace(4, false)
        assertEquals(listOf(5), slots.outside(setOf(0)))
    }

    @Test
    fun disabledLookaheadKeepsOnlyCurrentAndInvalidSelectionKeepsNothing() {
        assertEquals(setOf(500), ResolvedSourceSlots.retained(1000, 500, 0))
        assertTrue(ResolvedSourceSlots.retained(1000, 1000, 2).isEmpty())
    }
}
