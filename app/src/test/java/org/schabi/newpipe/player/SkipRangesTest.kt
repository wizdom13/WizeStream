package org.schabi.newpipe.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipRangesTest {
    @Test
    fun boundariesAndMerging() {
        val range = SkipRange(1000, 2000)
        assertTrue(range.contains(1000))
        assertFalse(range.contains(2000))
        val saved = listOf(range, SkipRange(3000, 5000))
        assertEquals(listOf(SkipRange(1000, 5000)), SkipRanges.add(saved, SkipRange(1900, 3000), 6000))
        assertEquals(saved, SkipRanges.add(saved, SkipRange(2000, 2400), 6000))
        assertEquals(saved, SkipRanges.add(saved, SkipRange(4000, 7000), 6000))
    }

    @Test
    fun localFilesAndProfilesHaveDistinctKeys() {
        val uri = "content://downloads/1"
        val key = SkipRanges.key("one", -1, uri)
        assertNotEquals(key, SkipRanges.key("two", -1, uri))
        assertNotEquals(key, SkipRanges.key("one", -1, uri + "2"))
        assertNotEquals(key, SkipRanges.key("one", 0, uri))
    }
}
