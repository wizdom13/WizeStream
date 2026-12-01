/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Application
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.PlayerBinding
import org.schabi.newpipe.player.ChannelPlaybackMuteController

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 35], application = Application::class)
class PlayerMutePlacementTest {
    private val context get() = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(context)

    @Before
    fun clearPreferences() {
        preferences.edit().clear().commit()
    }

    @Test
    fun oneMuteControlIsShownInEachPlacementForMainAndPopupPlayers() {
        val binding = binding()
        ChannelMuteControls.bind(binding, {}, {})
        for (popup in listOf(false, true)) {
            ChannelMuteControls.show(binding, popup)
            for (placement in listOf("fullscreen", "actions", "hidden", "unknown")) {
                select(placement)
                val expected = when (placement) {
                    "actions" -> binding.switchMute
                    "hidden" -> null
                    else -> if (popup) binding.popupMuteButton else binding.channelMuteButton
                }
                assertEquals(listOfNotNull(expected), buttons(binding).filter { it.visibility == View.VISIBLE })
                if (popup) assertEquals(View.VISIBLE, binding.popupFullscreenButton.visibility)
            }
        }
        ChannelMuteControls.bind(binding, null, null)
    }

    @Test
    fun movingOrHidingTheButtonPreservesSavedChannelMuteAndEveryLocationUsesThatAction() {
        val binding = binding()
        lateinit var mute: ChannelPlaybackMuteController
        mute = ChannelPlaybackMuteController(context) { ChannelMuteControls.update(binding, mute.isMuted, mute.hasChannelIdentity) }
        ChannelMuteControls.bind(binding, { mute.toggle() }, {})
        ChannelMuteControls.show(binding, false)
        mute.select(0, "video", "https://example.test/channel")
        binding.channelMuteButton.performClick()
        assertTrue(mute.isMuted)
        select("actions")
        assertTrue(mute.isMuted)
        assertEquals(context.getString(R.string.channel_playback_unmute), binding.switchMute.contentDescription)
        binding.switchMute.performClick()
        assertFalse(mute.isMuted)
        ChannelMuteControls.show(binding, true)
        select("fullscreen")
        binding.popupMuteButton.performClick()
        assertTrue(mute.isMuted)
        select("hidden")
        assertTrue(mute.isMuted)
        val restored = ChannelPlaybackMuteController(context) {}
        restored.select(0, "another-video", "https://example.test/channel")
        assertTrue(restored.isMuted)
        ChannelMuteControls.bind(binding, null, null)
    }

    @Test
    fun oldActionVisibilityDoesNotCompeteWithTheNewPlacementPreference() {
        preferences.edit().putStringSet(context.getString(R.string.visible_player_actions_key), setOf("mute", "boost")).commit()
        val binding = binding()
        ChannelMuteControls.bind(binding, {}, {})
        ChannelMuteControls.show(binding, false)
        assertEquals(View.VISIBLE, binding.channelMuteButton.visibility)
        select("actions")
        assertEquals(View.VISIBLE, binding.switchMute.visibility)
        assertEquals(setOf("boost"), PlayerActionVisibility.hidden(context))
        assertFalse(PlayerActionVisibility.actions.any { it.key == "mute" })
        ChannelMuteControls.bind(binding, null, null)
    }

    @Test
    fun bindingCleanupRemovesCallbacksAndPreferenceObservation() {
        val binding = binding()
        var clicks = 0
        ChannelMuteControls.bind(binding, { clicks++ }, {})
        ChannelMuteControls.show(binding, false)
        select("actions")
        ChannelMuteControls.bind(binding, null, null)
        select("hidden")
        assertEquals(View.VISIBLE, binding.switchMute.visibility)
        buttons(binding).forEach { it.performClick() }
        assertEquals(0, clicks)
    }

    private fun select(value: String) {
        preferences.edit().putString(PlayerMutePlacement.KEY, value).commit()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun buttons(binding: PlayerBinding) = listOf(binding.channelMuteButton, binding.popupMuteButton, binding.switchMute)

    private fun binding() = PlayerBinding.inflate(LayoutInflater.from(context))
}
