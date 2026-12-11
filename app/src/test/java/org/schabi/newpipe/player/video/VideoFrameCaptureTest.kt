/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoFrameCaptureTest {
    @Test
    fun keepsOrdinaryVideoDimensions() {
        assertEquals(1920 to 1080, VideoFrameCapture.dimensions(1920, 1080))
        assertEquals(1080 to 1920, VideoFrameCapture.dimensions(1080, 1920))
    }

    @Test
    fun rejectsEmptyAndBoundsLargeSurfaces() {
        assertNull(VideoFrameCapture.dimensions(0, 1080))
        assertNull(VideoFrameCapture.dimensions(1920, -1))
        val (width, height) = checkNotNull(VideoFrameCapture.dimensions(7680, 4320))
        assertEquals(3840, width)
        assertEquals(2160, height)
        assertTrue(width.toLong() * height <= VideoFrameCapture.MAX_PIXELS)
        val (wide, short) = checkNotNull(VideoFrameCapture.dimensions(Int.MAX_VALUE, 1))
        assertEquals(4096, wide)
        assertEquals(1, short)
    }
}
