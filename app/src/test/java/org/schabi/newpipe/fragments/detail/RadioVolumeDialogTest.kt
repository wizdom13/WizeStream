/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import com.google.android.material.slider.Slider
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyFloat
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.schabi.newpipe.R
import org.schabi.newpipe.player.PlaybackVolumeController
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.helper.AudioReactor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RadioVolumeDialogTest {
    private lateinit var activityController: ActivityController<AppCompatActivity>
    private lateinit var activity: AppCompatActivity
    private lateinit var player: Player
    private lateinit var reactor: AudioReactor
    private var volumeDialog: RadioVolumeDialog? = null
    private var deviceVolume = 4
    private var current = true

    @Before
    fun setUp() {
        activityController = Robolectric.buildActivity(AppCompatActivity::class.java)
        activity = activityController.get().apply { setTheme(R.style.DarkTheme) }
        activityController.setup().visible()
        PreferenceManager.getDefaultSharedPreferences(activity).edit().clear().commit()
        player = mock(Player::class.java)
        reactor = mock(AudioReactor::class.java)
        `when`(player.audioReactor).thenReturn(reactor)
        `when`(reactor.maxVolume).thenReturn(10)
        `when`(reactor.volume).thenAnswer { deviceVolume }
        doAnswer { invocation ->
            deviceVolume = invocation.getArgument(0)
            null
        }.`when`(reactor).setVolume(anyInt())
    }

    @After
    fun tearDown() {
        volumeDialog?.close()
        activityController.pause().stop().destroy()
    }

    @Test
    fun deviceSliderUsesRealMediaStepsAndTracksExternalVolumeWithoutPlaybackActions() {
        val dialog = show()
        val slider = slider(dialog)
        assertEquals(10f, slider.valueTo, 0f)
        assertEquals(4f, slider.value, 0f)
        assertEquals(activity.getString(R.string.radio_volume_device), slider.contentDescription)
        assertEquals("40%", dialog.findViewById<TextView>(R.id.radio_volume_value)!!.text.toString())

        press(slider, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(5, deviceVolume)
        repeat(20) { press(slider, KeyEvent.KEYCODE_DPAD_LEFT) }
        assertEquals(0, deviceVolume)
        repeat(20) { press(slider, KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertEquals(10, deviceVolume)
        verify(player, never()).independentPlayerVolume = anyFloat()
        verify(player, never()).playPause()
        verify(player, never()).toggleMute()

        deviceVolume = 2
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertEquals(2f, slider.value, 0f)
        assertEquals("20%", dialog.findViewById<TextView>(R.id.radio_volume_value)!!.text.toString())
    }

    @Test
    fun independentSliderKeepsSavedAttenuationAndTemporaryGainsWithoutChangingDeviceVolume() {
        val preferences = PreferenceManager.getDefaultSharedPreferences(activity)
        preferences.edit().putBoolean(activity.getString(R.string.independent_player_volume_key), true).commit()
        val volume = PlaybackVolumeController(activity, {}, {})
        volume.level = 0.03f
        volume.setFocusMultiplier(0.2f)
        `when`(player.isIndependentPlayerVolumeEnabled).thenAnswer { volume.isEnabled }
        `when`(player.independentPlayerVolume).thenAnswer { volume.level }
        doAnswer { invocation ->
            volume.level = invocation.getArgument(0)
            null
        }.`when`(player).independentPlayerVolume = anyFloat()

        val dialog = show()
        val slider = slider(dialog)
        assertEquals(100f, slider.valueTo, 0f)
        assertEquals(3f, slider.value, 0f)
        assertEquals(activity.getString(R.string.radio_volume_player), slider.contentDescription)
        press(slider, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(0.04f, volume.level, 0.000001f)
        assertEquals(0.0032f, volume.effectiveVolume(false, 0.5f, 0.8f), 0.000001f)
        assertEquals(0f, volume.effectiveVolume(true, 0.5f, 0.8f), 0f)
        assertEquals(0.04f, PlaybackVolumeController(activity, {}, {}).level, 0.000001f)
        verify(reactor, never()).setVolume(anyInt())
        verify(player, never()).toggleMute()
        assertEquals(4, deviceVolume)
    }

    @Test
    fun staleActionsAreRejectedAndModeOrOutputChangesDismissTheDialog() {
        val stale = show()
        current = false
        press(slider(stale), KeyEvent.KEYCODE_DPAD_RIGHT)
        assertFalse(stale.isShowing)
        assertEquals(4, deviceVolume)
        verify(reactor, never()).setVolume(anyInt())

        current = true
        val modeChanged = show()
        `when`(player.isIndependentPlayerVolumeEnabled).thenReturn(true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertFalse(modeChanged.isShowing)

        `when`(player.isIndependentPlayerVolumeEnabled).thenReturn(false)
        val outputChanged = show()
        `when`(reactor.maxVolume).thenReturn(15)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertFalse(outputChanged.isShowing)
    }

    @Test
    fun unavailableOutputCannotOpenAndClosingStopsRefresh() {
        `when`(reactor.maxVolume).thenReturn(0)
        val unavailable = RadioVolumeDialog(activity, player) { current }
        assertFalse(unavailable.show())
        assertFalse(unavailable.isShowing)
        `when`(reactor.maxVolume).thenReturn(10)
        val dialog = show()
        val slider = slider(dialog)
        volumeDialog!!.close()
        deviceVolume = 8
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertFalse(dialog.isShowing)
        assertEquals(4f, slider.value, 0f)
    }

    @Test
    fun boostUsesExistingPlayerGainWithoutChangingDeviceVolumeAndRejectsStaleInput() {
        var gain = 300
        `when`(player.isVolumeBoostAvailable).thenReturn(true)
        `when`(player.volumeBoostGainMb).thenAnswer { gain }
        doAnswer { invocation ->
            gain = invocation.getArgument(0)
            null
        }.`when`(player).volumeBoostGainMb = anyInt()
        val dialog = show()
        val boost = requireNotNull(dialog.findViewById<Slider>(R.id.radio_boost_slider))
        assertEquals(View.VISIBLE, dialog.findViewById<View>(R.id.radio_boost_controls)!!.visibility)
        assertEquals(1f, boost.value, 0f)
        press(boost, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(600, gain)
        assertEquals("+6 dB", dialog.findViewById<TextView>(R.id.radio_boost_value)!!.text.toString())
        verify(reactor, never()).setVolume(anyInt())
        verify(player, never()).playPause()

        gain = 1200
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertEquals(4f, boost.value, 0f)
        current = false
        press(boost, KeyEvent.KEYCODE_DPAD_LEFT)
        assertFalse(dialog.isShowing)
        assertEquals(1200, gain)
    }

    @Test
    fun unavailableBoostDoesNotExposeAnInertControl() {
        val dialog = show()
        assertEquals(View.GONE, dialog.findViewById<View>(R.id.radio_boost_controls)!!.visibility)
    }

    private fun show(): AlertDialog {
        volumeDialog?.close()
        volumeDialog = RadioVolumeDialog(activity, player) { current }
        assertTrue(volumeDialog!!.show())
        shadowOf(Looper.getMainLooper()).idle()
        return ShadowDialog.getLatestDialog() as AlertDialog
    }

    private fun slider(dialog: AlertDialog): Slider = requireNotNull(dialog.findViewById(R.id.radio_volume_slider))

    private fun press(slider: Slider, keyCode: Int) {
        slider.requestFocus()
        slider.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        slider.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }
}
