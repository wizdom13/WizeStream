package org.schabi.newpipe.player.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SponsorBlockSegmentRangeTest {
    @Test
    fun initialRangeStaysInsideVideo() {
        assertEquals(0.0 to 5.0, SponsorBlockSegmentRange.initial(-5.0, 60.0))
        val range = SponsorBlockSegmentRange.initial(60.0, 60.0)
        assertTrue(range.first < range.second)
        assertEquals(60.0, range.second, 0.0)
    }

    @Test
    fun previewRejectsInvalidOrOutOfRangeValues() {
        assertFalse(SponsorBlockSegmentRange.validBounds(10.0, 9.0, 60.0))
        assertNull(SponsorBlockSegmentRange.previewMillis(null, 60.0))
        assertNull(SponsorBlockSegmentRange.previewMillis(Double.NaN, 60.0))
        assertNull(SponsorBlockSegmentRange.previewMillis(61.0, 60.0))
        assertEquals(1234L, SponsorBlockSegmentRange.previewMillis(1.234, 60.0))
    }
}
