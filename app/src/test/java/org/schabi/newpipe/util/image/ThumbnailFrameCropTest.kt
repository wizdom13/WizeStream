/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.image

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ThumbnailFrameCropTest {
    @Test
    fun scaledStoryboardCoordinatesCropTheSelectedTile() {
        val sheet = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        sheet.eraseColor(Color.RED)
        sheet.setPixels(IntArray(160 * 90) { Color.BLUE }, 0, 160, 160, 90, 160, 90)
        // Metadata describes a 640x360 sheet; Coil decoded it at half size.
        val frame = ThumbnailStoryboardFrame("https://example.com/page.jpg", 640, 320, 180, 320, 180)
        val cropped = requireNotNull(DefaultThumbnailFrameBackend.cropFrame(sheet, frame))
        assertEquals(160, cropped.width)
        assertEquals(90, cropped.height)
        assertEquals(Color.BLUE, cropped.getPixel(80, 45))
        assertFalse(sheet.isRecycled)
    }

    @Test
    fun framesAreBoundedAndDoNotShareTheCoilOwnedPage() {
        val sheet = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val frame = ThumbnailStoryboardFrame("https://example.com/page.jpg", 1280, 0, 0, 1280, 720)
        val cropped = requireNotNull(DefaultThumbnailFrameBackend.cropFrame(sheet, frame))
        assertEquals(320, cropped.width)
        assertEquals(180, cropped.height)
        assertNotSame(sheet, cropped)
        assertFalse(sheet.isRecycled)

        val alreadySmall = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        val copied = requireNotNull(DefaultThumbnailFrameBackend.cropFrame(alreadySmall, frame.copy(sheetWidth = 160, width = 160, height = 90)))
        assertNotSame(alreadySmall, copied)
        copied.recycle()
        assertFalse(alreadySmall.isRecycled)
    }

    @Test
    fun brokenPageDimensionsDoNotProduceAMisleadingPartialCrop() {
        val sheet = Bitmap.createBitmap(320, 90, Bitmap.Config.ARGB_8888)
        val frame = ThumbnailStoryboardFrame("https://example.com/page.jpg", 320, 160, 90, 160, 90)
        assertNull(DefaultThumbnailFrameBackend.cropFrame(sheet, frame))
        sheet.recycle()
        assertNull(DefaultThumbnailFrameBackend.cropFrame(sheet, frame))
        assertTrue(sheet.isRecycled)
    }
}
