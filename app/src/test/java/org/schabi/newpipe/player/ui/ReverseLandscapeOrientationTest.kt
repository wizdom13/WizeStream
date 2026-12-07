package org.schabi.newpipe.player.ui

import android.content.pm.ActivityInfo
import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReverseLandscapeOrientationTest {
    @Test
    fun flipsBothNaturalPortraitAndNaturalLandscapeDisplays() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE, ReverseLandscapeOrientation.oppositeLandscape(Surface.ROTATION_0))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE, ReverseLandscapeOrientation.oppositeLandscape(Surface.ROTATION_90))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, ReverseLandscapeOrientation.oppositeLandscape(Surface.ROTATION_180))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, ReverseLandscapeOrientation.oppositeLandscape(Surface.ROTATION_270))
        assertNull(ReverseLandscapeOrientation.oppositeLandscape(-1))
    }

    @Test
    fun preservesOnlyAUserSelectedLandscapeLock() {
        val sensor = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val reverse = ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
        assertEquals(reverse, ReverseLandscapeOrientation.keepManualDirection(true, reverse, sensor))
        assertEquals(sensor, ReverseLandscapeOrientation.keepManualDirection(false, reverse, sensor))
        assertEquals(sensor, ReverseLandscapeOrientation.keepManualDirection(true, ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, sensor))
    }
}
