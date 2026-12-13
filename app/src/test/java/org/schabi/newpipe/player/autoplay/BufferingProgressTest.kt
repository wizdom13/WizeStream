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
}
