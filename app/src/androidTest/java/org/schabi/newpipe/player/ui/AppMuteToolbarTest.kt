// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.ui

import android.content.Context
import android.media.AudioManager
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.Toolbar
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.about.AboutActivity
import org.schabi.newpipe.player.AppPlaybackMute
import org.schabi.newpipe.settings.SettingsActivity

@RunWith(AndroidJUnit4::class)
class AppMuteToolbarTest {
    @Test
    fun replacingTheToolbarDoesNotInjectMuteIntoTheReplacementMenu() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            lateinit var replacement: Toolbar
            scenario.onActivity { activity ->
                assertTrue(activity.findViewById<View>(R.id.action_app_mute).isShown)
                activity.setSupportActionBar(null)
                replacement = Toolbar(activity)
                activity.setContentView(replacement)
                activity.setSupportActionBar(replacement)
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity {
                assertNull(replacement.menu.findItem(R.id.action_app_mute))
            }
        }
    }

    @Test
    fun muteIsNextToSearchAndSurvivesRecreationWithoutChangingSystemVolume() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val previous = preferences.all[AppPlaybackMute.KEY] as? Boolean
        preferences.edit().remove(AppPlaybackMute.KEY).commit()
        try {
            ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val toolbar = activity.findViewById<Toolbar>(R.id.toolbar)
                    val button = toolbar.findViewById<View>(R.id.action_app_mute)
                    assertTrue(button.isShown)
                    val search = toolbar.findViewById<View>(R.id.action_search)
                    assertTrue(search.isShown)
                    val actions = search.parent as ViewGroup
                    assertSame(actions, button.parent)
                    assertEquals(actions.indexOfChild(search) + 1, actions.indexOfChild(button))
                    assertEquals(activity.getString(R.string.mute_app), button.contentDescription)
                    assertTrue(button.performClick())
                    assertTrue(AppPlaybackMute.enabled(preferences))
                }
                scenario.recreate()
                scenario.onActivity { activity ->
                    val button = activity.findViewById<View>(R.id.action_app_mute)
                    assertEquals(activity.getString(R.string.unmute_app), button.contentDescription)
                    assertEquals(volume, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
                    assertTrue(button.performClick())
                    assertFalse(AppPlaybackMute.enabled(preferences))
                    assertEquals(volume, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
                }
            }
        } finally {
            preferences.edit().apply {
                if (previous == null) remove(AppPlaybackMute.KEY) else putBoolean(AppPlaybackMute.KEY, previous)
            }.commit()
        }
    }
}
