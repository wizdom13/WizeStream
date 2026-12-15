package org.schabi.newpipe.player.autoplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BufferingProgressTest {
    @Test
    fun slowBufferGrowthRestartsTimeoutWithoutTreatingBufferingAsFailure() {
        val progress = BufferingProgress(0, 0, 0)
        assertFalse(progress.stalled(0, 0, 29_999))
        assertFalse(progress.stalled(0, 200, 30_000))
        assertFalse(progress.stalled(0, 200, 59_999))
        assertTrue(progress.stalled(0, 200, 60_000))
    }

    @Test
    fun playbackProgressAlsoRestartsTimeout() {
        val progress = BufferingProgress(0, 200, 0)
        assertFalse(progress.stalled(100, 200, 30_000))
        assertTrue(progress.stalled(100, 200, 60_000))
    }

    @Test
    fun refillingTheSameRangeDoesNotHideAStall() {
        val progress = BufferingProgress(1_000, 5_000, 0)
        for (second in 1L..29L) {
            val drop = second % 2 * 100
            assertFalse(progress.stalled(1_000 - drop, 5_000 - drop, second * 1_000))
        }
        assertTrue(progress.stalled(1_000, 5_000, 30_000))
    }

    @Test
    fun newBufferGrowthAfterDiscardStillBuysAFullTimeout() {
        val progress = BufferingProgress(1_000, 5_000, 0)
        assertFalse(progress.stalled(1_000, 1_000, 15_000))
        assertFalse(progress.stalled(1_000, 5_001, 25_000))
        assertFalse(progress.stalled(1_000, 5_001, 54_999))
        assertTrue(progress.stalled(1_000, 5_001, 55_000))
    }
}
