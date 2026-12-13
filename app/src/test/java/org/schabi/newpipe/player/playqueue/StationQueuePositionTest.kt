package org.schabi.newpipe.player.playqueue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StationQueuePositionTest {
    @Test
    fun countUsesOneBasedPositionAndRejectsExhaustedQueues() {
        assertEquals(1, StationQueuePosition.position(0, 1))
        assertEquals(7, StationQueuePosition.position(6, 15))
        assertNull(StationQueuePosition.position(0, 0))
        assertNull(StationQueuePosition.position(3, 3))
        assertNull(StationQueuePosition.position(-1, 3))
    }
}
