/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayAspectRatioTest {
    @Test
    fun originalAndCommonShapesHaveStableValues() {
        assertEquals(0f, DisplayAspectRatio.parse("original")!!, 0f)
        val expected = listOf(0f, 1f, 4f / 3, 16f / 9, 2f, 21f / 9)
        assertEquals(expected, DisplayAspectRatio.presets.map(DisplayAspectRatio::parse))
        assertEquals(1.85f, DisplayAspectRatio.parse("1.85:1")!!, 0f)
    }

    @Test
    fun rejectsNonFiniteZeroNegativeUnboundedAndMalformedRatios() {
        for (value in listOf(null, "", "16", "1:2:3", "0:1", "-1:1", "NaN:1", "Infinity:1", "1:0", "10001:10001", "0.001:0.001", "1:5", "5:1")) {
            assertNull(value, DisplayAspectRatio.parse(value))
            assertEquals(DisplayAspectRatio.ORIGINAL, DisplayAspectRatio.sanitize(value))
        }
        assertEquals(0.25f, DisplayAspectRatio.parse("1:4")!!, 0f)
        assertEquals(4f, DisplayAspectRatio.parse("4:1")!!, 0f)
    }
}
