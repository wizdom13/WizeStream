/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.helper

import android.app.Application
import android.os.Bundle
import android.os.Looper
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import com.evernote.android.state.StateSaver
import com.google.android.material.checkbox.MaterialCheckBox
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.util.BridgeStateSaverInitializer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "en-rUS-w400dp-h800dp")
class PlaybackParameterDialogTest {
    private lateinit var host: ActivityController<TestActivity>
    private val activity get() = host.get()
    private val fragment get() = activity.supportFragmentManager.findFragmentByTag(TAG) as PlaybackParameterDialog
    private val dialog get() = fragment.requireDialog() as AlertDialog

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        BridgeStateSaverInitializer.init(context)
        host = Robolectric.buildActivity(TestActivity::class.java).setup().visible()
    }

    @After
    fun tearDown() {
        host.pause().stop().destroy()
    }

    @Test
    fun existingFactoryKeepsTheLiveExplanationAndDisablesSilenceSkipping() {
        PlaybackParameterDialog.newInstance(1.0, 1.0, true, false, activity)
            .showNow(activity.supportFragmentManager, TAG)

        assertUnavailable(R.string.skip_silence_unavailable_live)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(Triple(1f, 1f, false), activity.parameters)
    }

    @Test
    fun olderSavedDialogWithoutAReasonKeepsTheLiveExplanation() {
        val original = PlaybackParameterDialog.newInstance(1.0, 1.0, true, false, activity)
        val saved = Bundle()
        StateSaver.saveInstanceState(original, saved)
        saved.remove(saved.keySet().single { it.startsWith("skipSilenceUnavailableLabel") })

        val restored = PlaybackParameterDialog()
        StateSaver.restoreInstanceState(restored, saved)
        restored.showNow(activity.supportFragmentManager, TAG)

        assertUnavailable(R.string.skip_silence_unavailable_live)
    }

    @Test
    fun voiceTranslationExplanationAndDisabledStateSurviveActivityRecreation() {
        val original = PlaybackParameterDialog.newInstance(
            1.25,
            1.25,
            true,
            false,
            R.string.skip_silence_unavailable_voice_over,
            activity
        )
        original.showNow(activity.supportFragmentManager, TAG)
        assertUnavailable(R.string.skip_silence_unavailable_voice_over)

        host.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        activity.supportFragmentManager.executePendingTransactions()

        assertNotSame(original, fragment)
        assertUnavailable(R.string.skip_silence_unavailable_voice_over)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(Triple(1.25f, 1.25f, false), activity.parameters)
    }

    private fun assertUnavailable(@StringRes label: Int) {
        assertTrue(dialog.isShowing)
        val checkbox = requireNotNull(dialog.findViewById<MaterialCheckBox>(R.id.skipSilenceCheckbox))
        assertFalse(checkbox.isEnabled)
        assertFalse(checkbox.isChecked)
        assertEquals(activity.getString(label), checkbox.text.toString())
    }

    class TestActivity : AppCompatActivity(), PlaybackParameterDialog.Callback {
        var parameters: Triple<Float, Float, Boolean>? = null

        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.LightTheme)
            super.onCreate(savedInstanceState)
        }

        override fun onPlaybackParameterChanged(playbackTempo: Float, playbackPitch: Float, playbackSkipSilence: Boolean) {
            parameters = Triple(playbackTempo, playbackPitch, playbackSkipSilence)
        }
    }

    companion object {
        private const val TAG = "playback-parameters"
    }
}
