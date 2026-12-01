/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.views

import android.app.Activity
import android.app.Application
import android.view.View.MeasureSpec
import androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
import androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
import androidx.preference.PreferenceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.player.ui.DisplayAspectRatio

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DisplayAspectRatioSurfaceTest {
    private val context = RuntimeEnvironment.getApplication()
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)

    @After
    fun restorePreferences() {
        preferences.edit().clear().commit()
    }

    @Test
    fun chosenShapeChangesDisplayWithoutReplacingTheSourcesGeometry() {
        val surface = ExpandableSurfaceView(context, null)
        surface.setAspectRatio(16f / 9)
        surface.setDisplayAspectRatio(1f)
        layout(surface)
        assertEquals(600, surface.measuredWidth)
        assertEquals(600, surface.measuredHeight)
        assertEquals(16f / 9, surface.videoAspectRatio, 0f)
        surface.setDisplayAspectRatio(0f)
        layout(surface)
        assertEquals(1000, surface.measuredWidth)
        assertEquals(562, surface.measuredHeight)
    }

    @Test
    fun zoomCropsSelectedShapeButFillStillUsesTheViewport() {
        val surface = ExpandableSurfaceView(context, null)
        surface.setAspectRatio(16f / 9)
        surface.setDisplayAspectRatio(1f)
        surface.setResizeMode(RESIZE_MODE_ZOOM)
        layout(surface)
        assertEquals(1000, surface.measuredWidth)
        assertEquals(600, surface.measuredHeight)
        assertEquals(1000f / 600, surface.scaleY, 0.001f)
        surface.setResizeMode(RESIZE_MODE_FILL)
        layout(surface)
        assertEquals(1f, surface.scaleX, 0f)
        assertEquals(1f, surface.scaleY, 0f)
    }

    @Test
    fun savedChoiceUpdatesAnAttachedPlayerAndSurvivesNewMetadata() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val surface = ExpandableSurfaceView(activity.get(), null)
            activity.get().setContentView(surface)
            surface.setAspectRatio(16f / 9)
            preferences.edit().putString(DisplayAspectRatio.KEY, "4:3").commit()
            assertEquals(4f / 3, surface.effectiveAspectRatio, 0f)
            surface.clearAspectRatio()
            surface.setAspectRatio(9f / 16)
            assertEquals(4f / 3, surface.effectiveAspectRatio, 0f)
            preferences.edit().putString(DisplayAspectRatio.KEY, "original").commit()
            assertEquals(9f / 16, surface.effectiveAspectRatio, 0f)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    private fun layout(surface: ExpandableSurfaceView) {
        surface.measure(MeasureSpec.makeMeasureSpec(1000, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(600, MeasureSpec.EXACTLY))
        surface.layout(0, 0, surface.measuredWidth, surface.measuredHeight)
    }
}
