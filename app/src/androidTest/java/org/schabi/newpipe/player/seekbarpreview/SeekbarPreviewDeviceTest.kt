/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.seekbarpreview

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.view.View
import android.widget.ImageView
import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.Frameset
import org.schabi.newpipe.util.image.ImageStrategy
import org.schabi.newpipe.util.image.PreferredImageQuality

/** Uses the production Coil loader, bitmap crop and presenter, not a fake bitmap loader. */
@RunWith(AndroidJUnit4::class)
class SeekbarPreviewDeviceTest {
    @Test
    fun decodesAndDisplaysTheSelectedFrameAtBothQualities() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val previousQuality = PreferredImageQuality.fromPreferenceKey(
            context,
            preferences.getString(context.getString(R.string.image_quality_key), context.getString(R.string.image_quality_default))
        )
        val high = File.createTempFile("storyboard-high-", ".png", context.cacheDir)
        val low = File.createTempFile("storyboard-low-", ".png", context.cacheDir)
        val holder = SeekbarPreviewThumbnailHolder()
        try {
            ImageStrategy.setPreferredImageQuality(PreferredImageQuality.MEDIUM)
            writeSprite(high, 160, 90)
            writeSprite(low, 80, 45)
            val frames = listOf(
                Frameset(listOf(Uri.fromFile(high).toString()), 160, 90, 2, 1000, 2, 1),
                Frameset(listOf(Uri.fromFile(low).toString()), 80, 45, 2, 1000, 2, 1)
            )
            for ((quality, width, height) in listOf(Triple(0, 160, 90), Triple(1, 80, 45))) {
                val completed = CountDownLatch(1)
                val failure = AtomicReference<Throwable>()
                instrumentation.runOnMainSync {
                    val target = ImageView(context)
                    holder.resetFrom(context, frames, quality)
                    holder.requestBitmapAt(1000) { crop ->
                        // The holder initially reports null while decoding is in flight.
                        if (crop != null) {
                            try {
                                assertEquals(width, crop.width)
                                assertEquals(height, crop.height)
                                assertEquals(Color.BLUE, crop.getPixel(width / 2, height / 2))
                                SeekbarPreviewThumbnailHelper.tryResizeAndSetSeekbarPreviewThumbnail(
                                    context,
                                    crop,
                                    target
                                ) { width * 4 }
                                assertEquals(View.VISIBLE, target.visibility)
                                val displayed = (target.drawable as BitmapDrawable).bitmap
                                assertFalse(displayed.isRecycled)
                                assertEquals(Color.BLUE, displayed.getPixel(displayed.width / 2, displayed.height / 2))
                            } catch (error: Throwable) {
                                failure.set(error)
                            } finally {
                                target.setImageDrawable(null)
                                completed.countDown()
                            }
                        }
                    }
                }
                assertTrue("The real storyboard request did not produce a crop at quality $quality", completed.await(10, TimeUnit.SECONDS))
                failure.get()?.let { throw it }
            }
        } finally {
            instrumentation.runOnMainSync { holder.clear() }
            ImageStrategy.setPreferredImageQuality(previousQuality)
            high.delete()
            low.delete()
        }
    }

    private fun writeSprite(file: File, width: Int, height: Int) {
        val bitmap = Bitmap.createBitmap(width * 2, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.RED)
            val paint = Paint().apply { color = Color.BLUE }
            canvas.drawRect(width.toFloat(), 0f, (width * 2).toFloat(), height.toFloat(), paint)
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
    }
}
