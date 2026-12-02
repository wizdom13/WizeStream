/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.content.ClipboardManager
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.Format
import androidx.media3.exoplayer.ExoPlayer
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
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
import org.robolectric.shadows.ShadowToast
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.DirectStreamDetailsBinding
import org.schabi.newpipe.player.PlaybackPresentationMode
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.helper.AudioReactor
import org.schabi.newpipe.player.info.PlaybackInformation
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor
import org.schabi.newpipe.player.playqueue.DirectStreamFavorites
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h800dp-port")
class DirectStreamDetailsControllerTest {
    private lateinit var activityController: ActivityController<AppCompatActivity>
    private lateinit var activity: AppCompatActivity
    private lateinit var binding: DirectStreamDetailsBinding
    private lateinit var controller: DirectStreamDetailsController
    private val actions = mutableListOf<String>()

    @Before
    fun setUp() {
        activityController = Robolectric.buildActivity(AppCompatActivity::class.java)
        activity = activityController.get()
        activity.setTheme(R.style.DarkTheme)
        activityController.setup().visible()
        binding = DirectStreamDetailsBinding.inflate(activity.layoutInflater)
        activity.setContentView(binding.root)
        controller = DirectStreamDetailsController(
            activity,
            binding,
            Runnable { actions += "play" },
            Runnable { actions += "background" },
            Runnable { actions += "popup" },
            Runnable { actions += "video" }
        )
    }

    @After
    fun tearDown() {
        controller.close()
        activityController.pause().stop().destroy()
    }

    @Test
    fun openingRadioPreservesAudioAndTransportSelectsAdjacentStationsInsteadOfRestarting() {
        val previous = radio("Previous")
        val selected = radio("Selected")
        val next = radio("Next")
        val queue = LocalMediaPlayQueue(listOf(previous, selected, next), 1)
        val player = activePlayer(selected, queue)
        `when`(player.playWhenReady).thenReturn(true)
        `when`(player.audioPlayerSelected()).thenReturn(true)
        controller.bind(selected, player)

        assertEquals(View.VISIBLE, binding.root.visibility)
        assertEquals(View.GONE, binding.directStreamTvModes.visibility)
        assertEquals(activity.getString(R.string.pause), binding.directStreamPlayPause.text.toString())
        assertTrue(binding.directStreamSleepTimer.isEnabled)
        assertTrue(actions.isEmpty())
        verify(player, never()).setPlaybackPresentationMode(PlaybackPresentationMode.VIDEO)
        verify(player, never()).playPause()

        binding.directStreamPrevious.performClick()
        binding.directStreamNext.performClick()
        verify(player).selectQueueItem(previous)
        verify(player).selectQueueItem(next)
        verify(player, never()).playPrevious()
        binding.directStreamPlayPause.performClick()
        verify(player).playPause()
        assertTrue(actions.isEmpty())

        `when`(player.playWhenReady).thenReturn(false)
        controller.bind(selected, player)
        assertEquals(activity.getString(R.string.play), binding.directStreamPlayPause.text.toString())
        controller.bind(null, player)
        assertEquals(View.GONE, binding.root.visibility)
        queue.dispose()
    }

    @Test
    fun tvControlsAndCopiedIdsUseTheSelectedSourceWithoutInferringIptvProvenance() {
        val channel = tv(DirectStreamDescriptor.Source.IPTV_ORG, "IPTV-org")
        controller.bind(channel, null)
        assertEquals(View.VISIBLE, binding.directStreamTvModes.visibility)
        assertTrue(binding.directStreamSummary.text.contains("IPTV-org channel ID: News.lb@HD"))
        binding.directStreamCopyId.performClick()
        assertEquals("News.lb@HD", activity.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
        binding.directStreamBackground.performClick()
        binding.directStreamPopup.performClick()
        binding.directStreamWatch.performClick()
        assertEquals(listOf("background", "popup", "video"), actions)
        assertFalse(binding.directStreamPip.isEnabled)

        val imported = tv(DirectStreamDescriptor.Source.PLAYLIST, "My channels")
        controller.bind(imported, null)
        assertTrue(binding.directStreamSummary.text.contains("Channel ID: News.lb@HD"))
        assertFalse(binding.directStreamSummary.text.contains("IPTV-org"))
        binding.directStreamCopyDetails.performClick()
        val copied = activity.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertTrue(copied.contains("My channels"))
        assertFalse(copied.contains("token=secret"))

        controller.bind(radio("No source descriptor"), null)
        assertEquals(View.GONE, binding.directStreamCopyId.visibility)
        assertEquals(View.GONE, binding.directStreamFavorite.visibility)
        assertFalse(binding.directStreamSummary.text.contains("News.lb"))
        assertEquals(View.GONE, binding.directStreamTvModes.visibility)
    }

    @Test
    fun informationUsesTheActiveDecoderAndClosesWhenTheStationOrViewChanges() {
        val station = radio("Playing")
        val player = activePlayer(station)
        val engine = mock(ExoPlayer::class.java)
        val information = PlaybackInformation().apply { attach(engine) }
        `when`(engine.audioFormat).thenReturn(Format.Builder().setSampleMimeType("audio/opus").setAverageBitrate(128_000).build())
        `when`(player.playbackInformation).thenReturn(information)
        controller.bind(station, player)
        binding.directStreamInformation.performClick()
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(dialog.isShowing)
        val message = requireNotNull(dialog.findViewById<TextView>(android.R.id.message))
        assertTrue(message.text.contains("audio/opus"))
        assertTrue(message.text.contains("128 kb/s"))
        assertFalse(message.text.contains(station.url))

        `when`(engine.audioFormat).thenReturn(Format.Builder().setSampleMimeType("audio/aac").build())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertTrue(message.text.contains("audio/aac"))
        controller.bind(radio("Different"), player)
        assertFalse(dialog.isShowing)
        assertFalse(binding.directStreamInformation.isEnabled)
        assertFalse(binding.directStreamSleepTimer.isEnabled)
        assertFalse(binding.directStreamPrevious.isEnabled)

        controller.bind(station, player)
        binding.directStreamInformation.performClick()
        val reopened = ShadowDialog.getLatestDialog()
        controller.setVisible(false)
        assertFalse(reopened.isShowing)
        information.detach()
    }

    @Test
    fun favoriteButtonWritesTheSelectingProfileAndRejectsActionsAfterProfileChange() {
        val owner = ProfileManager.getActiveProfileId(activity)
        val station = radio("Saved").apply {
            directStreamDescriptor = DirectStreamDescriptor(owner, DirectStreamDescriptor.Source.CUSTOM)
        }
        controller.bind(station, null)
        await { binding.directStreamFavorite.isEnabled }
        binding.directStreamFavorite.performClick()
        await { binding.directStreamFavorite.isEnabled && binding.directStreamFavorite.isActivated }
        assertEquals(true, runBlocking { DirectStreamFavorites.isFavorite(activity, station) })

        val other = requireNotNull(ProfileManager.createProfile(activity, "Other"))
        assertTrue(ProfileManager.setActiveProfile(activity, other.id))
        controller.refresh()
        assertFalse(binding.directStreamFavorite.isEnabled)
        binding.directStreamFavorite.performClick()
        binding.directStreamPlayPause.performClick()
        assertTrue(actions.isEmpty())
        assertTrue(ProfileManager.setActiveProfile(activity, owner))
        assertEquals(true, runBlocking { DirectStreamFavorites.isFavorite(activity, station) })
    }

    @Test
    fun aSameUrlInTheActiveProfileCannotControlAQueueOrSourceOwnedByAnotherProfile() {
        val originalProfile = ProfileManager.getActiveProfileId(activity)
        val oldStation = radio("Shared station").apply {
            directStreamDescriptor = DirectStreamDescriptor(originalProfile, DirectStreamDescriptor.Source.CUSTOM)
        }
        val other = requireNotNull(ProfileManager.createProfile(activity, "Other"))
        assertTrue(ProfileManager.setActiveProfile(activity, other.id))
        val selected = radio("Shared station").apply {
            directStreamDescriptor = DirectStreamDescriptor(other.id, DirectStreamDescriptor.Source.CUSTOM)
        }
        assertTrue(oldStation.isSameItem(selected))
        try {
            listOf(oldStation to oldStation, selected to oldStation, oldStation to selected).forEach { (queued, playing) ->
                val queue = LocalMediaPlayQueue(listOf(radio("Previous"), queued, radio("Next")), 1)
                val player = activePlayer(playing, queue)
                `when`(player.playWhenReady).thenReturn(true)
                controller.bind(selected, player)
                assertEquals(activity.getString(R.string.play), binding.directStreamPlayPause.text.toString())
                assertFalse(binding.directStreamPrevious.isEnabled)
                assertFalse(binding.directStreamNext.isEnabled)
                assertFalse(binding.directStreamSleepTimer.isEnabled)
                assertFalse(binding.directStreamInformation.isEnabled)
                assertFalse(binding.directStreamAudioPlayer.isEnabled)
                binding.directStreamPlayPause.performClick()
                verify(player, never()).playPause()
                queue.dispose()
            }
            assertEquals(listOf("play", "play", "play"), actions)
        } finally {
            assertTrue(ProfileManager.setActiveProfile(activity, originalProfile))
        }
    }

    @Test
    fun radioVolumeKeepsPausedQueueAndClosesOnItemPlayerVisibilityOrProfileChanges() {
        val owner = ProfileManager.getActiveProfileId(activity)
        val station = radio("Paused").apply {
            directStreamDescriptor = DirectStreamDescriptor(owner, DirectStreamDescriptor.Source.CUSTOM)
        }
        val queue = LocalMediaPlayQueue(listOf(station, radio("Next")), 0)
        val player = volumePlayer(station, queue)
        `when`(player.playWhenReady).thenReturn(false)
        controller.bind(station, player)
        controller.showRadioVolume()
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue(dialog.isShowing)
        assertSame(queue, player.playQueue)
        assertEquals(0, queue.index)
        verify(player, never()).playPause()
        verify(player, never()).setRecovery()
        assertTrue(actions.isEmpty())

        controller.bind(radio("Different"), player)
        assertFalse(dialog.isShowing)
        controller.bind(station, player)
        controller.showRadioVolume()
        val replaced = ShadowDialog.getLatestDialog()
        controller.bind(station, volumePlayer(station, queue))
        assertFalse(replaced.isShowing)
        controller.showRadioVolume()
        val hidden = ShadowDialog.getLatestDialog()
        controller.setVisible(false)
        assertFalse(hidden.isShowing)
        controller.setVisible(true)
        controller.showRadioVolume()
        val oldProfile = ShadowDialog.getLatestDialog()
        val other = requireNotNull(ProfileManager.createProfile(activity, "Other"))
        try {
            assertTrue(ProfileManager.setActiveProfile(activity, other.id))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            assertFalse(oldProfile.isShowing)
        } finally {
            assertTrue(ProfileManager.setActiveProfile(activity, owner))
            queue.dispose()
        }
    }

    @Test
    fun inactiveOrMismatchedRadioVolumeNeverStartsPlaybackOrControlsAnotherProfile() {
        val owner = ProfileManager.getActiveProfileId(activity)
        val station = radio("Selected").apply {
            directStreamDescriptor = DirectStreamDescriptor(owner, DirectStreamDescriptor.Source.CUSTOM)
        }
        controller.bind(station, null)
        controller.showRadioVolume()
        assertEquals(activity.getString(R.string.radio_volume_unavailable), ShadowToast.getTextOfLatestToast())
        assertTrue(actions.isEmpty())

        val other = requireNotNull(ProfileManager.createProfile(activity, "Other"))
        val oldStation = radio("Selected").apply {
            directStreamDescriptor = DirectStreamDescriptor(other.id, DirectStreamDescriptor.Source.CUSTOM)
        }
        val player = volumePlayer(oldStation)
        controller.bind(station, player)
        controller.showRadioVolume()
        assertEquals(activity.getString(R.string.radio_volume_unavailable), ShadowToast.getTextOfLatestToast())
        assertTrue(actions.isEmpty())
        verify(player, never()).playPause()
        verify(player, never()).setRecovery()
    }

    @Test
    fun volumeDialogKeepsTheOpeningProfileEvenForLegacyStationsWithoutADescriptor() {
        val owner = ProfileManager.getActiveProfileId(activity)
        val station = radio("Legacy")
        val player = volumePlayer(station)
        controller.bind(station, player)
        controller.showRadioVolume()
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue(dialog.isShowing)
        val other = requireNotNull(ProfileManager.createProfile(activity, "Other"))
        try {
            assertTrue(ProfileManager.setActiveProfile(activity, other.id))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            assertFalse(dialog.isShowing)
            assertTrue(actions.isEmpty())
        } finally {
            assertTrue(ProfileManager.setActiveProfile(activity, owner))
        }
    }

    private fun radio(name: String) = PlayQueueItem.radioStation(name, "https://radio.example/${name.replace(' ', '_')}", "Country · Language", false, null)

    private fun tv(source: DirectStreamDescriptor.Source, name: String) = PlayQueueItem.liveTv(
        "News",
        "https://tv.example/live.m3u8?token=secret",
        "News",
        "application/x-mpegURL",
        null
    ).apply {
        directStreamDescriptor = DirectStreamDescriptor(ProfileManager.getActiveProfileId(activity), source, name, channelId = "News.lb@HD")
    }

    private fun activePlayer(item: PlayQueueItem, queue: LocalMediaPlayQueue = LocalMediaPlayQueue(listOf(item), 0)): Player = mock(Player::class.java).also {
        `when`(it.exoPlayerIsNull()).thenReturn(false)
        `when`(it.currentItem).thenReturn(item)
        `when`(it.playQueue).thenReturn(queue)
    }

    private fun volumePlayer(item: PlayQueueItem, queue: LocalMediaPlayQueue = LocalMediaPlayQueue(listOf(item), 0)): Player = activePlayer(item, queue).also {
        val reactor = mock(AudioReactor::class.java)
        `when`(reactor.maxVolume).thenReturn(10)
        `when`(reactor.volume).thenReturn(4)
        `when`(it.audioReactor).thenReturn(reactor)
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        assertTrue("The favorites operation did not complete", condition())
    }
}
