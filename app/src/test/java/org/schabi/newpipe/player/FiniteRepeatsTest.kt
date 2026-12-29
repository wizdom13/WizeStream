// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FiniteRepeatsTest {
    @Test
    fun finishOnlyOnceWhenLastReplayStarts() {
        val count = FiniteRepeats()
        count.start(2)
        assertFalse(count.consume())
        assertTrue(count.consume())
        assertFalse(count.consume())
        count.start(1)
        assertTrue(count.consume())
    }

    @Test
    fun cancelledCountCannotEndARegularLoop() {
        val count = FiniteRepeats()
        count.start(1)
        count.clear()
        assertFalse(count.consume())
    }
}
