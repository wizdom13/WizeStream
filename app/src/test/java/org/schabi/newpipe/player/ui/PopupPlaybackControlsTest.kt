/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.PlayerBinding
import org.schabi.newpipe.player.PlaybackPresentationMode
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.PlayerType
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.util.SerializedCache

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PopupPlaybackControlsTest {
    @Test
    fun backgroundButtonRetainsQueuePositionAndPlayStateAndDetachesWithThePopup() {
        val app = RuntimeEnvironment.getApplication()
        val context = ContextThemeWrapper(app, R.style.LightTheme)
        val binding = PlayerBinding.inflate(LayoutInflater.from(context))
        val button = binding.popupBackgroundButton
        assertEquals(View.GONE, button.visibility)
        for (ready in listOf(true, false)) {
            val player = mock(Player::class.java)
            `when`(player.playbackPresentationMode).thenReturn(PlaybackPresentationMode.VIDEO)
            val controls = PopupPlaybackControls(binding, player)
            controls.bind()
            controls.refresh()
            assertEquals(View.VISIBLE, button.visibility)
            val row = binding.secondaryControls.getChildAt(0) as ViewGroup
            assertTrue(row.indexOfChild(button) < row.indexOfChild(binding.listenModeButton))
            button.performClick()
            assertNull(shadowOf(app).nextStartedService)
            val queue = LocalMediaPlayQueue(
                listOf("one", "two").map { PlayQueueItem.localMedia(it, "file:///media/$it", 80, "", "", "", "video/mp4", -1, true, null) },
                1
            )
            `when`(player.playQueue).thenReturn(queue)
            `when`(player.playWhenReady).thenReturn(ready)
            org.mockito.Mockito.doAnswer {
                queue.setRecovery(queue.index, 42000)
                null
            }.`when`(player).setRecovery()
            button.performClick()
            verify(player).setRecovery()
            val intent = requireNotNull(shadowOf(app).nextStartedService)
            assertEquals(PlayerType.AUDIO, androidx.core.content.IntentCompat.getSerializableExtra(intent, Player.PLAYER_TYPE, PlayerType::class.java))
            assertEquals(ready, intent.getBooleanExtra(Player.PLAY_WHEN_READY, !ready))
            assertTrue(intent.getBooleanExtra(Player.RESUME_PLAYBACK, false))
            val delivered = SerializedCache.getInstance().take(requireNotNull(intent.getStringExtra(Player.PLAY_QUEUE_KEY)), PlayQueue::class.java)
            assertTrue(queue.equalStreamsAndIndex(requireNotNull(delivered)))
            assertEquals(1, delivered.index)
            assertEquals(42000L, delivered.item!!.recoveryPosition)
            controls.close()
            assertEquals(View.GONE, button.visibility)
            button.performClick()
            assertNull(shadowOf(app).nextStartedService)
        }
    }

    @Test
    fun onlyThePopupPinsTheBackgroundButtonAheadOfTheSavedActions() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)
        val binding = PlayerBinding.inflate(LayoutInflater.from(context))
        val row = binding.secondaryControls.getChildAt(0) as ViewGroup
        val player = mock(Player::class.java)
        `when`(player.playbackPresentationMode).thenReturn(PlaybackPresentationMode.VIDEO)
        val controls = PopupPlaybackControls(binding, player)
        val saved = listOf("cast", "share", "captions")
        val actions = listOf(binding.castToPairedDevice, binding.share, binding.shareShortcut)
        PortraitPlayerActions.save(context, saved)
        try {
            PortraitPlayerActions.apply(binding.secondaryControls)
            assertEquals(actions, row.children.take(3).toList())
            controls.bind()
            repeat(2) {
                controls.refresh()
                assertEquals(listOf(binding.popupBackgroundButton) + actions, row.children.take(4).toList())
            }
            controls.close()
            PortraitPlayerActions.apply(binding.secondaryControls)
            assertEquals(actions, row.children.take(3).toList())
            assertEquals(saved, PortraitPlayerActions.keys(context).take(3))
        } finally {
            PortraitPlayerActions.reset(context)
        }
    }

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
