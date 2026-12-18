package org.schabi.newpipe.player.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class QuickSpeedSheetTest {
    @Test
    fun presetsAreOrderedAndExactlyReachableWithTheSlider() {
        val speeds = QuickSpeedSheet.speeds
        assertEquals(12, speeds.size)
        assertEquals(speeds.distinct().sorted(), speeds)
        speeds.forEach { assertEquals(it, QuickSpeedSheet.tick(it) / 20f, 0f) }
        assertEquals(20, QuickSpeedSheet.tick(1f))
        assertEquals(5, QuickSpeedSheet.tick(0.1f))
        assertEquals(80, QuickSpeedSheet.tick(10f))
    }
}
