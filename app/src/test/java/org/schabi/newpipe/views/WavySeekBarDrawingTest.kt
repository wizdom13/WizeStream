/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.views

import android.app.Activity
import android.app.Application
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.schabi.newpipe.R
import org.schabi.newpipe.download.PreciseStreamSegment

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "mdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WavySeekBarDrawingTest {
    @Before
    fun preferences() {
        PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication()).edit().clear().putString(WavySeekBar.STYLE_KEY, "wavy").commit()
    }

    @Test
    fun flatBufferedAndRemainingRangesDoNotContinueUnderThePlayedWave() {
        val seekBar = bar()
        val bitmap = draw(seekBar)
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(6, 20))
        assertNotEquals(Color.TRANSPARENT, bitmap.getPixel(6, 24))
        assertEquals(Color.GREEN, bitmap.getPixel(80, 20))
        assertEquals(Color.RED, bitmap.getPixel(180, 20))
    }

    @Test
    fun movingBackwardRestoresBufferAndChangingStyleRestoresTheStandardTrack() {
        val seekBar = bar()
        draw(seekBar)
        seekBar.progress = 0
        assertEquals(Color.GREEN, draw(seekBar).getPixel(6, 20))
        seekBar.progress = 25_000
        PreferenceManager.getDefaultSharedPreferences(seekBar.context).edit().putString(WavySeekBar.STYLE_KEY, "standard").commit()
        shadowOf(Looper.getMainLooper()).idle()
        assertNotEquals(Color.TRANSPARENT, draw(seekBar).getPixel(6, 20))
    }

    @Test
    fun chapterGapsRemainVisibleAndCannotEraseTheThumb() {
        val seekBar = bar()
        seekBar.setChapters(listOf(PreciseStreamSegment("Buffered chapter", 35_000)))
        assertEquals(Color.TRANSPARENT, draw(seekBar).getPixel(84, 20))
        val thumb = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
            setSize(10, 10)
        }
        val withThumb = bar(thumb)
        withThumb.setChapters(listOf(PreciseStreamSegment("At thumb", 25_000)))
        val bitmap = draw(withThumb)
        assertEquals(Color.WHITE, bitmap.getPixel(withThumb.paddingLeft - withThumb.thumbOffset + thumb.bounds.centerX(), withThumb.paddingTop + thumb.bounds.centerY()))
    }

    @Test
    fun tintedTrackClonesRetainTheUnplayedRange() {
        val track = UnplayedSeekBarTrack(1f).apply {
            playedFraction = 0.5f
            setTintList(ColorStateList.valueOf(Color.GREEN))
        }
        val clone = track.constantState!!.newDrawable().mutate()
        clone.setBounds(0, 0, 100, 4)
        val bitmap = Bitmap.createBitmap(100, 4, Bitmap.Config.ARGB_8888)
        clone.draw(Canvas(bitmap))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(25, 2))
        assertEquals(Color.GREEN, bitmap.getPixel(75, 2))
    }

    private fun bar(thumb: Drawable? = null): WavySeekBar {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setTheme(R.style.LightTheme)
        return WavySeekBar(activity).apply {
            activity.setContentView(this, FrameLayout.LayoutParams(240, 40))
            background = null
            this.thumb = thumb
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            setPadding(0, 0, 0, 0)
            max = 100_000
            progress = 25_000
            secondaryProgress = 50_000
            progressTintList = ColorStateList.valueOf(Color.BLUE)
            secondaryProgressTintList = ColorStateList.valueOf(Color.GREEN)
            progressBackgroundTintList = ColorStateList.valueOf(Color.RED)
            measure(View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(40, View.MeasureSpec.EXACTLY))
            layout(0, 0, 240, 40)
        }
    }

    private fun draw(view: View): Bitmap {
        assertEquals(240, view.width)
        assertEquals(40, view.height)
        return Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }
}
