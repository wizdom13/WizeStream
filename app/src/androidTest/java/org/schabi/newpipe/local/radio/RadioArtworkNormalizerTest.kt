/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RadioArtworkNormalizerTest {
    @Test
    fun largeArtworkIsResizedWithoutStretchingAndPreservesTransparency() {
        val input = png(1024, 512)
        val result = RadioArtworkNormalizer.normalize(input.inputStream())
        assertTrue(result.size <= RadioArtworkNormalizer.MAX_OUTPUT_BYTES)
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(result, 0, result.size))
        try {
            assertEquals(256, bitmap.width)
            assertEquals(128, bitmap.height)
            assertEquals(128, Color.alpha(bitmap.getPixel(50, 50)))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun smallArtworkIsNotUpscaled() {
        val result = RadioArtworkNormalizer.normalize(png(32, 64).inputStream())
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(result, 0, result.size))
        try {
            assertEquals(32, bitmap.width)
            assertEquals(64, bitmap.height)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun rejectsInvalidAndExcessiveSourceDimensions() {
        listOf(byteArrayOf(), "not an image".toByteArray(), png(8193, 1)).forEach { input ->
            assertThrows(IOException::class.java) {
                RadioArtworkNormalizer.normalize(input.inputStream())
            }
        }
    }

    @Test
    fun readsAtMostOneByteBeyondTheInputBudgetAndLeavesCallerStreamOpen() {
        var read = 0
        var closed = false
        val input = object : InputStream() {
            override fun read(): Int {
                read++
                return 0
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                buffer.fill(0, offset, offset + length)
                read += length
                return length
            }

            override fun close() {
                closed = true
            }
        }
        assertThrows(IOException::class.java) { RadioArtworkNormalizer.normalize(input) }
        assertEquals(RadioArtworkNormalizer.MAX_INPUT_BYTES + 1, read)
        assertTrue(!closed)
    }

    private fun png(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.argb(128, 40, 80, 120))
            return ByteArrayOutputStream().also {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }
}
