/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.voiceover

import android.app.Application
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Timeline
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.preference.PreferenceManager
import java.util.Optional
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyFloat
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.PlaybackParametersController
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.mediaitem.StreamInfoTag
import org.schabi.newpipe.player.mediasource.LoadedMediaSource
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.playqueue.SinglePlayQueue
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VoiceOverControllerIntegrationTest {
    private val context = RuntimeEnvironment.getApplication()
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)

    @Before
    fun setUp() {
        preferences.edit().clear().commit()
        ProfileManager.getActiveProfileId(context)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun readingAvailabilityAndObservingQueueNeverStartsProviderWork() {
        Fixture().use { fixture ->
            repeat(3) { assertNotNull(fixture.controller.currentTarget()) }
            fixture.controller.onMediaChanged()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(fixture.provider.pending.isEmpty())
            assertEquals(VoiceOverPhase.IDLE, fixture.controller.state.value.phase)
        }
    }

    @Test
    fun aResultBeforeQueueEventDeliveryCannotUseTheOldAttachedMediaSource() {
        // Hold the queue notification to test the completion guard independently of its observer.
        Fixture(observeQueue = false).use { fixture ->
            fixture.start()
            val oldSource = fixture.mediaItem
            fixture.queue.index = 1
            assertSame(oldSource, fixture.engine.currentMediaItem)
            assertNull(fixture.controller.currentTarget())
            fixture.provider.pending.single().complete(VoiceOverResult.Success(INVALID_AUDIO_URL))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("The stale result must not even attempt audio preparation", VoiceOverPhase.IDLE, fixture.controller.state.value.phase)
            assertFalse(fixture.controller.isPlaybackActive)
            fixture.assertPrimaryUnchanged()
        }
    }

    @Test
    fun realQueueSelectionCancelsADuplicateUrlWhileTheNextSourceIsStillLoading() {
        Fixture().use { fixture ->
            val staleTarget = fixture.start()
            val pending = fixture.provider.pending.single()
            val oldSource = fixture.mediaItem
            assertEquals(fixture.queue.getItem(0)?.url, fixture.queue.getItem(1)?.url)
            fixture.queue.index = 1
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Queue selection must cancel the pending coroutine immediately", pending.isCancelled)
            assertEquals(VoiceOverPhase.IDLE, fixture.controller.state.value.phase)
            assertSame(oldSource, fixture.engine.currentMediaItem)
            fixture.controller.onMediaChanged()
            assertFalse(fixture.controller.start(staleTarget, "auto", "ru"))
            pending.progress(VoiceOverProgress(VoiceOverProgress.Phase.TRANSLATING, 10))
            pending.complete(VoiceOverResult.Success(INVALID_AUDIO_URL))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(VoiceOverPhase.IDLE, fixture.controller.state.value.phase)
            fixture.load(requireNotNull(fixture.queue.item))
            fixture.controller.onMediaChanged()
            assertTrue(fixture.controller.start(requireNotNull(fixture.controller.currentTarget()), "auto", "en"))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(2, fixture.provider.pending.size)
            fixture.assertPrimaryUnchanged()
        }
    }

    @Test
    fun reselectingTheSameOccurrenceKeepsTheRequestAndQueueReplacementDisposesOldObserver() {
        Fixture().use { fixture ->
            fixture.start()
            val first = fixture.provider.pending.single()
            fixture.queue.index = 0
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(first.isCancelled)
            assertEquals(VoiceOverPhase.STARTING, fixture.controller.state.value.phase)
            val oldQueue = fixture.queue
            fixture.replaceQueue()
            assertTrue(first.isCancelled)
            fixture.start()
            val second = fixture.provider.pending.last()
            oldQueue.index = 1
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(second.isCancelled)
            assertEquals(VoiceOverPhase.STARTING, fixture.controller.state.value.phase)
            fixture.queue.index = 1
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(second.isCancelled)
            assertEquals(VoiceOverPhase.IDLE, fixture.controller.state.value.phase)
        }
    }

    @Test
    fun theRealProfilePreferenceListenerCancelsPendingWorkAndRejectsTheOldDialogTarget() {
        Fixture().use { fixture ->
            val target = fixture.start()
            val pending = fixture.provider.pending.single()
            val other = requireNotNull(ProfileManager.createProfile(context, "Other viewer"))
            assertTrue(ProfileManager.setActiveProfile(context, other.id))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(pending.isCancelled)
            assertFalse(fixture.controller.start(target, "auto", "ru"))
            pending.complete(VoiceOverResult.Success(INVALID_AUDIO_URL))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(VoiceOverPhase.IDLE, fixture.controller.state.value.phase)
            assertFalse(fixture.controller.isPlaybackActive)
        }
    }

    @Test
    fun newlyRevealedPrivacyOrDynamicTimelineStopsPendingTranslation() {
        for (dynamic in listOf(false, true)) {
            Fixture().use { fixture ->
                fixture.start()
                val pending = fixture.provider.pending.single()
                if (dynamic) fixture.dynamic = true else fixture.info.privacy = StreamExtractor.Privacy.UNLISTED
                fixture.controller.onMediaChanged()
                assertEquals(VoiceOverPhase.IDLE, fixture.controller.state.value.phase)
                assertTrue(pending.isCancelled)
                assertNull(fixture.controller.currentTarget())
                pending.complete(VoiceOverResult.Success(INVALID_AUDIO_URL))
                shadowOf(Looper.getMainLooper()).idle()
                assertFalse(fixture.controller.isPlaybackActive)
            }
        }
    }

    @Test
    fun voiceModeTemporarilyDisablesSilenceSkippingAndRestoresTheCurrentPreference() {
        Fixture().use { fixture ->
            var activeVoice = false
            var engineSkipping = false
            `when`(fixture.player.isVoiceOverPlaybackActive).thenAnswer { activeVoice }
            `when`(fixture.player.currentStreamInfo).thenReturn(Optional.empty())
            `when`(fixture.engine.currentTimeline).thenReturn(Timeline.EMPTY)
            doAnswer {
                engineSkipping = it.getArgument(0)
                null
            }.`when`(fixture.engine).setSkipSilenceEnabled(anyBoolean())
            val key = context.getString(R.string.playback_skip_silence_key)
            preferences.edit().putBoolean(key, true).commit()
            val parameters = PlaybackParametersController(fixture.player)
            parameters.refreshSkipSilence()
            assertTrue(engineSkipping)
            activeVoice = true
            parameters.refreshSkipSilence()
            assertFalse(parameters.skipSilenceAvailable)
            assertFalse(engineSkipping)
            parameters.setParameters(1.5f, 0.9f, false)
            assertTrue("Editing speed during voice mode must not erase the skipping preference", preferences.getBoolean(key, false))
            activeVoice = false
            parameters.refreshSkipSilence()
            assertTrue(engineSkipping)
            activeVoice = true
            parameters.refreshSkipSilence()
            preferences.edit().putBoolean(key, false).commit()
            activeVoice = false
            parameters.refreshSkipSilence()
            assertFalse("Leaving voice mode must use the current setting, not a saved stale value", engineSkipping)
        }
    }

    private inner class Fixture(observeQueue: Boolean = true) : AutoCloseable {
        val player = mock(Player::class.java)
        val engine = mock(ExoPlayer::class.java)
        val provider = ControlledProvider()
        val info = StreamInfo(0, VIDEO_ID, VIDEO_URL, "Public clip").apply {
            duration = 120
            streamType = StreamType.VIDEO_STREAM
            privacy = StreamExtractor.Privacy.PUBLIC
            uploaderName = "Test channel"
        }
        val queues = mutableListOf<SinglePlayQueue>()
        var queue = newQueue()
        lateinit var loadedItem: PlayQueueItem
        lateinit var mediaItem: MediaItem
        var dynamic = false
        val controller: VoiceOverController

        init {
            load(requireNotNull(queue.item))
            `when`(player.context).thenReturn(context)
            `when`(player.prefs).thenReturn(preferences)
            `when`(player.getExoPlayer()).thenReturn(engine)
            `when`(player.exoPlayer).thenReturn(engine)
            `when`(player.playQueue).thenAnswer { queue }
            `when`(player.currentItem).thenAnswer { loadedItem }
            `when`(engine.applicationLooper).thenReturn(Looper.getMainLooper())
            `when`(engine.currentMediaItem).thenAnswer { mediaItem }
            `when`(engine.isCurrentMediaItemDynamic).thenAnswer { dynamic }
            `when`(engine.playbackParameters).thenReturn(PlaybackParameters.DEFAULT)
            controller = VoiceOverController(player, provider)
            controller.attach(engine)
            if (observeQueue) controller.observeQueue(queue)
        }

        fun load(item: PlayQueueItem) {
            loadedItem = item
            val source = ProgressiveMediaSource.Factory(DataSource.Factory { error("Fixture media must never be opened") })
                .createMediaSource(MediaItem.fromUri(VIDEO_URL))
            mediaItem = LoadedMediaSource(source, StreamInfoTag.of(info), item, Long.MAX_VALUE).mediaItem
        }

        fun start(): VoiceOverTarget {
            val target = requireNotNull(controller.currentTarget())
            assertTrue(controller.start(target, VoiceOverLanguages.AUTO, "ru"))
            shadowOf(Looper.getMainLooper()).idle()
            return target
        }

        fun replaceQueue() {
            queue = newQueue()
            load(requireNotNull(queue.item))
            controller.observeQueue(queue)
        }

        fun assertPrimaryUnchanged() {
            verify(engine, never()).setVolume(anyFloat())
            verify(engine, never()).seekTo(anyLong())
            verify(engine, never()).play()
            verify(engine, never()).pause()
        }

        private fun newQueue() = SinglePlayQueue(
            List(2) {
                StreamInfoItem(0, VIDEO_URL, "Same public clip", StreamType.VIDEO_STREAM).apply { duration = 120 }
            },
            0
        ).also {
            it.init()
            queues += it
        }

        override fun close() {
            controller.release()
            queues.forEach { it.dispose() }
            provider.pending.filterNot { it.completed }.forEach { it.complete(VoiceOverResult.Failure("test_cleanup")) }
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private class ControlledProvider : VoiceOverProvider {
        val pending = mutableListOf<Pending>()

        override suspend fun translate(request: VoiceOverRequest, onProgress: (VoiceOverProgress) -> Unit): VoiceOverResult = suspendCoroutine {
            pending += Pending(onProgress, it)
        }
    }

    private class Pending(val progress: (VoiceOverProgress) -> Unit, private val continuation: Continuation<VoiceOverResult>) {
        var completed = false
            private set
        val isCancelled: Boolean get() = continuation.context[Job]?.isCancelled == true

        fun complete(result: VoiceOverResult) {
            check(!completed)
            completed = true
            continuation.resume(result)
        }
    }

    private companion object {
        const val VIDEO_ID = "abcdefghijk"
        const val VIDEO_URL = "https://www.youtube.com/watch?v=abcdefghijk"
        const val INVALID_AUDIO_URL = "http://voice.invalid/never-opened.mp3"
    }
}
