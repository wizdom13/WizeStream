// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.ui

import android.app.Application
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ControlFadeTest {
    @Test
    fun independentPresetsAndCustomValuesRespectImmediateTransitions() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication())
        assertEquals(400L, ControlFade.duration(prefs, true, 400))
        prefs.edit().putString("player_fade_in", "fast").putString("player_fade_out", "custom").putInt("player_fade_out_ms", 900).commit()
        assertEquals(150L, ControlFade.duration(prefs, true, 300))
        assertEquals(900L, ControlFade.duration(prefs, false, 300))
        assertEquals(0L, ControlFade.duration(prefs, false, 0))
    }
}
