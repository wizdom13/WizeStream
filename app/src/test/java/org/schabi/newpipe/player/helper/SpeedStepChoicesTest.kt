/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.helper

import android.app.Application
import androidx.preference.PreferenceManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.player.gesture.MainPlayerGestureListener

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SpeedStepChoicesTest {
    @Test
    fun rejectsMalformedStepsAndRestoresDefaults() {
        for (invalid in listOf("1 2 3", "0 1 2 3", "1 2 3 101", "1 2 3 3", "1 2 3 NaN", "1.5 2 3 4")) {
            assertNull(PlaybackParameterPreferences.parseSteps(invalid))
        }
        assertArrayEquals(floatArrayOf(0.01f, 0.05f, 0.10f, 0.25f), PlaybackParameterPreferences.parseSteps(""), 0f)
    }

    @Test
    fun selectionSurvivesEditingAndFallsBackWhenRemoved() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val key = context.getString(R.string.playback_step_choices_key)
        prefs.edit().putString(key, "3, 7, 15, 50").putFloat(context.getString(R.string.adjustment_step_key), 0.07f).commit()
        assertEquals(0.07f, PlaybackParameterPreferences.getAdjustmentStep(context), 0f)
        assertEquals(1.07f, MainPlayerGestureListener.calculatePlaybackSpeed(1f, 24f, 24f, 0.07f), 0.0001f)
        prefs.edit().putString(key, "3 8 15 50").commit()
        assertEquals(0.50f, PlaybackParameterPreferences.getAdjustmentStep(context), 0f)
        prefs.edit().putString(key, "bad").commit()
        assertEquals(0.25f, PlaybackParameterPreferences.getAdjustmentStep(context), 0f)
    }
}
