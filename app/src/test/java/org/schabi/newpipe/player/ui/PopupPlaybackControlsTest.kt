/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.PlayerBinding
import org.schabi.newpipe.player.PlaybackPresentationMode
import org.schabi.newpipe.player.Player

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PopupPlaybackControlsTest {
    @Test
    fun popupRefreshUsesSavedOrderAndPreservesHiddenControlsAndClicks() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)
        val binding = PlayerBinding.inflate(LayoutInflater.from(context))
        val row = binding.secondaryControls.getChildAt(0) as ViewGroup
        val original = row.children.toSet()
        val player = mock(Player::class.java)
        `when`(player.playbackPresentationMode).thenReturn(PlaybackPresentationMode.VIDEO)
        val controls = PopupPlaybackControls(binding, player)
        binding.share.visibility = View.GONE
        controls.bind()
        try {
            PortraitPlayerActions.save(context, listOf("listen", "share", "boost"))
            controls.refresh()
            assertTrue(row.indexOfChild(binding.listenModeButton) in 0 until row.indexOfChild(binding.volumeBoostButton))
            assertEquals(View.GONE, binding.share.visibility)
            binding.listenModeButton.performClick()
            verify(player).setPlaybackPresentationMode(PlaybackPresentationMode.LISTEN_VISUALIZER)

            PortraitPlayerActions.save(context, listOf("boost", "listen"))
            controls.refresh()
            controls.refresh()
            assertTrue(row.indexOfChild(binding.volumeBoostButton) in 0 until row.indexOfChild(binding.listenModeButton))
            assertEquals(original, row.children.toSet())
        } finally {
            controls.close()
            PortraitPlayerActions.reset(context)
        }
    }
}
