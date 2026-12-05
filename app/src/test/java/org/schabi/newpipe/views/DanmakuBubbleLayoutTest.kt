/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.views

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuBubbleLayoutTest {
    @Test
    fun movingUrlsCanExceedTheViewportButFixedMessagesCannot() {
        assertEquals(2410, DanmakuBubbleLayout.width(320, 2400f, 10, true))
        assertEquals(320, DanmakuBubbleLayout.width(320, 2400f, 10, false))
        assertEquals(16384, DanmakuBubbleLayout.width(320, Float.MAX_VALUE, 0, true))
        assertTrue(DanmakuBubbleLayout.duration(8000L, 320, 2410, true) > 8000L)
        assertEquals(8000L, DanmakuBubbleLayout.duration(8000L, 320, 2410, false))
        assertEquals(30_000L, DanmakuBubbleLayout.duration(Long.MAX_VALUE, 320, 2410, true))
    }

    @Test
    fun textBoundsPreserveCodePointsAndOriginalMessage() {
        val url = "https://example.test/" + "a".repeat(300)
        assertEquals(url, DanmakuBubbleLayout.displayText(url, true))
        val original = "😀".repeat(3000)
        val displayed = DanmakuBubbleLayout.displayText(original, true)
        assertEquals(2049, displayed.codePointCount(0, displayed.length))
        assertTrue(displayed.endsWith("…"))
        assertEquals(3000, original.codePointCount(0, original.length))
        assertEquals("Line one Line two", DanmakuBubbleLayout.displayText("Line one\nLine two", true))
    }

    @Test
    fun malformedFontScaleAndRowCountAreBounded() {
        assertEquals(1f, DanmakuBubbleLayout.fontScale(Double.NaN), 0f)
        assertEquals(2f, DanmakuBubbleLayout.fontScale(900.0), 0f)
        assertEquals(48, DanmakuBubbleLayout.maxBubbles(Int.MAX_VALUE))
    }
}
