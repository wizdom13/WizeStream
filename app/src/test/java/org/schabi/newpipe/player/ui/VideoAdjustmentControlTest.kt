/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Application
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import java.util.Optional
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.framework
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.PlaybackPresentationMode
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.video.VideoAdjustmentController
import org.schabi.newpipe.player.video.VideoAdjustmentState

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class VideoAdjustmentControlTest {
    private lateinit var activityController: ActivityController<AppCompatActivity>
    private lateinit var button: PlayerActionImageButton
    private lateinit var control: VideoAdjustmentControl
    private val player = mock(Player::class.java)
    private var metadata: MediaItemTag? = null
    private var mode = PlaybackPresentationMode.VIDEO

    @Before
    fun setUp() {
        activityController = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = activityController.get().apply { setTheme(R.style.DarkTheme) }
        activityController.setup()
        button = PlayerActionImageButton(activity).apply { id = R.id.videoAdjustmentsButton }
        activity.setContentView(button)
        PlayerActionVisibility.save(activity, emptySet())
        `when`(player.currentMetadata).thenAnswer { metadata }
        `when`(player.playbackPresentationMode).thenAnswer { mode }
        `when`(player.videoAdjustments).thenReturn(VideoAdjustmentController(VideoAdjustmentState(), {}, {}, {}))
        control = VideoAdjustmentControl.forMainPlayer(button, player) { Optional.of(activity) }
    }

    @After
    fun tearDown() {
        control.close()
        activityController.pause().stop().destroy()
        framework().clearInlineMocks()
    }

    @Test
    fun absentMetadataAndEveryAudioTypeHideTheActionEvenInVideoPresentation() {
        assertEquals(View.GONE, button.visibility)
        for (type in listOf(StreamType.AUDIO_STREAM, StreamType.AUDIO_LIVE_STREAM, StreamType.POST_LIVE_AUDIO_STREAM)) {
            select(type)
            assertEquals(View.GONE, button.visibility)
            button.performClick()
            assertNull(ShadowDialog.getLatestDialog())
        }
    }

    @Test
    fun onlyVideoPresentationOfVideoMediaOffersAdjustments() {
        for (type in listOf(StreamType.VIDEO_STREAM, StreamType.LIVE_STREAM, StreamType.POST_LIVE_STREAM)) {
            select(type)
            for (presentation in PlaybackPresentationMode.entries) {
                mode = presentation
                control.refresh()
                assertEquals(if (presentation == PlaybackPresentationMode.VIDEO) View.VISIBLE else View.GONE, button.visibility)
            }
            mode = PlaybackPresentationMode.VIDEO
        }
    }

    @Test
    fun metadataAndListenTransitionsDismissTheOpenDialogAndVideoCanReopenIt() {
        select(StreamType.VIDEO_STREAM)
        button.performClick()
        val first = requireNotNull(ShadowDialog.getLatestDialog())
        assertTrue(first.isShowing)
        button.performClick()
        assertSame(first, ShadowDialog.getLatestDialog())

        select(StreamType.AUDIO_STREAM)
        assertFalse(first.isShowing)
        assertEquals(View.GONE, button.visibility)
        select(StreamType.VIDEO_STREAM)
        button.performClick()
        val second = requireNotNull(ShadowDialog.getLatestDialog())
        assertTrue(second.isShowing)
        mode = PlaybackPresentationMode.LISTEN_VISUALIZER
        control.refresh()
        assertFalse(second.isShowing)
        assertEquals(View.GONE, button.visibility)

        mode = PlaybackPresentationMode.VIDEO
        control.refresh()
        button.performClick()
        assertTrue(ShadowDialog.getLatestDialog().isShowing)
    }

    @Test
    fun aLateClickRechecksCurrentCapabilityBeforeOpening() {
        select(StreamType.VIDEO_STREAM)
        metadata = tag(StreamType.AUDIO_STREAM)
        button.performClick()
        assertEquals(View.GONE, button.visibility)
        assertNull(ShadowDialog.getLatestDialog())
    }

    @Test
    fun userPreferencesCannotEnableAudioToolsOrBeLostWhenVideoReturns() {
        select(StreamType.VIDEO_STREAM)
        PlayerActionVisibility.save(button.context, setOf("adjust"))
        control.refresh()
        assertEquals(View.GONE, button.visibility)
        button.performClick()
        assertNull(ShadowDialog.getLatestDialog())

        select(StreamType.AUDIO_STREAM)
        PlayerActionVisibility.save(button.context, emptySet())
        control.refresh()
        assertEquals(View.GONE, button.visibility)
        select(StreamType.VIDEO_STREAM)
        assertEquals(View.VISIBLE, button.visibility)
        PlayerActionVisibility.save(button.context, setOf("adjust"))
        select(StreamType.AUDIO_STREAM)
        select(StreamType.VIDEO_STREAM)
        assertEquals(View.GONE, button.visibility)
    }

    @Test
    fun closingTheUiDismissesItsDialogAndReleasesTheAction() {
        select(StreamType.VIDEO_STREAM)
        button.performClick()
        val dialog = requireNotNull(ShadowDialog.getLatestDialog())
        control.close()
        assertFalse(dialog.isShowing)
        assertFalse(button.hasOnClickListeners())
        control.refresh()
        assertEquals(View.GONE, button.visibility)
    }

    private fun select(type: StreamType) {
        metadata = tag(type)
        control.refresh()
    }

    private fun tag(type: StreamType): MediaItemTag = mock(MediaItemTag::class.java).also {
        `when`(it.streamType).thenReturn(type)
    }
}
