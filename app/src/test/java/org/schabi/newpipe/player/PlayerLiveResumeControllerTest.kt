/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.app.Application
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import io.reactivex.rxjava3.core.Completable
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.ArgumentMatchers.nullable
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.framework
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.database.stream.model.LiveResumeEntity
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.local.history.LiveResumeRepository
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PlayerLiveResumeControllerTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val player = mock(Player::class.java, RETURNS_DEEP_STUBS)
    private val engine = mock(ExoPlayer::class.java)
    private val timeline = mock(Timeline::class.java)
    private val repository = mock(LiveResumeRepository::class.java)
    private var item = PlayQueueItem(
        StreamInfo(0, "live", "https://example.org/live", "Live").apply {
            streamType = StreamType.LIVE_STREAM
            duration = -1
        }
    )
    private var queue: PlayQueue = LocalMediaPlayQueue(listOf(item), 0)
    private var currentItem: PlayQueueItem? = item
    private val window = Timeline.Window().apply {
        isSeekable = true
        isDynamic = true
        liveConfiguration = MediaItem.LiveConfiguration.Builder().build()
        presentationStartTimeMs = BROADCAST_START
        windowStartTimeMs = BROADCAST_START + 500_000
        defaultPositionUs = 100_000_000
        durationUs = 120_000_000
    }
    private val recorded = mutableListOf<LiveResumePosition?>()
    private val tag = mock(MediaItemTag::class.java)
    private var position = 30_000L
    private lateinit var profile: String
    private lateinit var controller: PlayerLiveResumeController

    @Before fun setup() {
        profile = ProfileManager.getActiveProfileId(context)
        `when`(player.context).thenReturn(context)
        `when`(player.playQueue).thenAnswer { queue }
        `when`(player.currentItem).thenAnswer { currentItem }
        `when`(player.exoPlayer).thenReturn(engine)
        `when`(player.getExoPlayer()).thenReturn(engine)
        `when`(engine.currentTimeline).thenReturn(timeline)
        `when`(engine.currentMediaItemIndex).thenReturn(0)
        `when`(engine.currentPosition).thenAnswer { position }
        `when`(engine.contentPosition).thenAnswer { position }
        `when`(engine.duration).thenAnswer { window.durationMs }
        `when`(engine.playbackState).thenReturn(Media3Player.STATE_READY)
        `when`(engine.isCurrentMediaItemSeekable).thenAnswer { window.isSeekable }
        `when`(engine.isCurrentMediaItemDynamic).thenAnswer { window.isDynamic }
        `when`(timeline.windowCount).thenReturn(1)
        `when`(timeline.getWindow(eq(0), any(Timeline.Window::class.java))).thenReturn(window)
        `when`(tag.serviceId).thenAnswer { item.serviceId }
        `when`(tag.streamUrl).thenAnswer { item.url }
        `when`(engine.currentMediaItem).thenReturn(MediaItem.fromUri(item.url).buildUpon().setTag(tag).build())
        `when`(repository.clear(anyString(), any() ?: item)).thenReturn(Completable.complete())
        doAnswer {
            recorded += it.getArgument<LiveResumePosition?>(2)
            Completable.complete()
        }.`when`(repository).record(anyString(), any() ?: item, nullable(LiveResumePosition::class.java))
        controller = PlayerLiveResumeController(player, repository)
        controller.beginQueue(queue)
        doAnswer {
            controller.cancelPending()
            null
        }.`when`(player).cancelLiveResume()
        doAnswer {
            controller.update()
            null
        }.`when`(player).updateLiveResume()
        doAnswer {
            currentItem = it.getArgument(0)
            null
        }.`when`(player).setCurrentItemForPlaybackSynchronization(any() ?: item)
    }

    @After fun cleanup() {
        framework().clearInlineMocks()
    }

    @Test fun aSlidingWindowResumesTheSameProgramMomentOnce() {
        prepare()
        window.windowStartTimeMs += 10_000
        controller.update()
        window.windowStartTimeMs += 10_000
        controller.update()
        verify(engine, times(1)).seekTo(20_000)
        verify(engine, never()).seekToDefaultPosition()
    }

    @Test fun canonicalizedSourceRestoresTheCheckpointOnlyForItsExactOriginalUrl() {
        val info = StreamInfo(item.serviceId, "live", "https://example.org/canonical", "Live").apply {
            streamType = StreamType.LIVE_STREAM
            originalUrl = "https://example.org/unrelated"
        }
        `when`(tag.streamUrl).thenReturn(info.url)
        `when`(tag.maybeStreamInfo).thenReturn(java.util.Optional.of(info))
        `when`(engine.currentMediaItem).thenReturn(MediaItem.fromUri(info.url).buildUpon().setTag(tag).build())
        prepare()
        controller.update()
        verify(engine, never()).seekTo(anyLong())
        verify(engine, never()).seekToDefaultPosition()

        info.originalUrl = item.url
        controller.update()
        verify(engine).seekTo(30_000L)
        verify(engine, never()).seekToDefaultPosition()
    }

    @Test fun placeholderTimelinesWaitForBroadcastAnchors() {
        prepare()
        window.isPlaceholder = true
        controller.update()
        verify(engine, never()).seekTo(anyLong())
        window.isPlaceholder = false
        window.windowStartTimeMs += 10_000
        controller.update()
        verify(engine).seekTo(20_000)
    }

    @Test fun initialQueueSynchronizationFinishesItsDefaultSeekBeforeTheCheckpointIsApplied() {
        currentItem = null
        prepare()
        controller.update()
        verify(engine, never()).seekTo(anyLong())
        PlayerQueueSynchronizer(
            player,
            mock(PlayerHistoryController::class.java),
            mock(PlaybackParametersController::class.java),
            mock(PlayerThumbnailController::class.java)
        ).synchronize(item, true)
        val order = inOrder(engine)
        order.verify(engine).seekToDefaultPosition(0)
        order.verify(engine).seekTo(30_000)
        controller.update()
        verify(engine, times(1)).seekTo(30_000)
    }

    @Test fun expiredPointsJoinLiveInsteadOfClampingToAnotherProgramMoment() {
        prepare()
        window.windowStartTimeMs += 40_000
        controller.update()
        verify(engine).seekToDefaultPosition()
        verify(engine, never()).seekTo(anyLong())
        verify(repository).clear(profile, item)
    }

    @Test fun aNewBroadcastAtTheSameUrlNeverReceivesTheOldPosition() {
        prepare()
        window.presentationStartTimeMs += 1_000
        controller.update()
        verify(engine).seekToDefaultPosition()
        verify(engine, never()).seekTo(anyLong())
    }

    @Test fun youtubeZeroOriginUsesItsValidatedVideoBroadcastIdentity() {
        setSource("https://www.youtube.com/watch?v=abcdefghijk")
        window.presentationStartTimeMs = 0
        window.windowStartTimeMs = 500_000
        assertTrue(controller.saveCheckpoint())
        val saved = requireNotNull(recorded.single())
        assertEquals(0L, saved.presentationStartMs)
        assertEquals(530_000L, saved.positionTimeMs)
        controller.prepare(queue, PlaybackResumeState.Live(LiveResumeEntity(profile, 1, 0, 530_000, 600_000), LiveResumeRepository.generation(profile)))
        window.windowStartTimeMs += 10_000
        controller.update()
        verify(engine).seekTo(20_000)
        verify(engine, never()).seekToDefaultPosition()
    }

    @Test fun zeroOriginDoesNotMakeAReusableYoutubeChannelEndpointSafe() {
        setSource("https://www.youtube.com/@channel/live")
        window.presentationStartTimeMs = 0
        window.windowStartTimeMs = 500_000
        assertTrue(controller.saveCheckpoint())
        assertNull(recorded.single())
        controller.prepare(queue, PlaybackResumeState.Live(LiveResumeEntity(profile, 1, 0, 530_000, 600_000), LiveResumeRepository.generation(profile)))
        controller.update()
        verify(engine).seekToDefaultPosition()
        verify(engine, never()).seekTo(anyLong())
    }

    @Test fun absentProgramDateFallsBackToLive() {
        prepare()
        window.windowStartTimeMs = C.TIME_UNSET
        controller.update()
        verify(engine).seekToDefaultPosition()
        verify(engine, never()).seekTo(anyLong())
    }

    @Test fun unseekableLiveDoesNotWaitForeverForADvrWindow() {
        prepare()
        window.isSeekable = false
        window.durationUs = C.TIME_UNSET
        controller.update()
        window.isSeekable = true
        window.durationUs = 120_000_000
        controller.update()
        verify(engine, times(1)).seekToDefaultPosition()
        verify(engine, never()).seekTo(anyLong())
    }

    @Test fun aCheckpointBeyondTheNewSafeLivePositionIsRejected() {
        prepare()
        window.defaultPositionUs = 20_000_000
        controller.update()
        verify(engine).seekToDefaultPosition()
        verify(engine, never()).seekTo(anyLong())
    }

    @Test fun anEndedArchiveDoesNotInterpretTheLiveCheckpointAsVodProgress() {
        prepare()
        window.isDynamic = false
        window.liveConfiguration = null
        controller.update()
        verify(engine, never()).seekTo(anyLong())
        verify(engine, never()).seekToDefaultPosition()
        verify(repository).clear(profile, item)
    }

    @Test fun actualLiveTimelinesRejectRelativeHistoryEvenWhenMetadataSaidVod() {
        controller.guardOnDemandResume(queue, profile)
        controller.update()
        verify(engine).seekToDefaultPosition()
        verify(engine, never()).seekTo(anyLong())
    }

    @Test fun aUserSeekSupersedesPendingResume() {
        prepare()
        PlayerSeekController(player).seekTo(40_000)
        controller.update()
        verify(engine).seekTo(40_000)
        verify(engine, never()).seekTo(30_000)
        verify(engine, never()).seekToDefaultPosition()
    }

    @Test fun seekingBeyondTheSafeLivePositionUsesTheDefaultInsteadOfTheUnsafeTail() {
        val seek = PlayerSeekController(player)
        seek.seekTo(99_000)
        verify(engine).seekTo(99_000)
        verify(engine, never()).seekToDefaultPosition()

        seek.seekTo(119_000)
        verify(player).prepareForLiveSeek()
        verify(engine).seekToDefaultPosition()
        verify(engine, never()).seekTo(119_000)
    }

    @Test fun dvrSeekWaitsForTheOwnedAndResolvedTimelineWindow() {
        val seek = PlayerSeekController(player)
        currentItem = null
        seek.seekTo(40_000)
        verify(engine, never()).seekTo(anyLong())
        verify(player, never()).cancelLiveResume()

        currentItem = item
        window.isPlaceholder = true
        seek.seekTo(40_000)
        verify(engine, never()).seekTo(anyLong())
        verify(player, never()).cancelLiveResume()

        window.isPlaceholder = false
        seek.seekTo(40_000)
        verify(player).cancelLiveResume()
        verify(engine).seekTo(40_000)
    }

    @Test fun unknownOrPlaceholderDefaultDoesNotReportTheLiveEdge() {
        val seek = PlayerSeekController(player)
        window.defaultPositionUs = C.TIME_UNSET
        assertFalse(seek.isLiveEdge())
        window.defaultPositionUs = 30_000_000
        window.isPlaceholder = true
        assertFalse(seek.isLiveEdge())
        window.isPlaceholder = false
        assertTrue(seek.isLiveEdge())
    }

    @Test fun aDifferentQueueAndTeardownDiscardPendingResume() {
        prepare()
        queue = LocalMediaPlayQueue(listOf(item), 0)
        controller.update()
        prepare()
        controller.clear()
        controller.update()
        verify(engine, never()).seekTo(anyLong())
    }

    @Test fun profileChangesCancelPendingResumeAndDoNotSaveUnderTheNewViewer() {
        prepare()
        requireNotNull(ProfileManager.createProfile(context, "Other viewer"))
        controller.update()
        assertTrue(controller.saveCheckpoint())
        assertTrue(recorded.isEmpty())
        assertTrue(ProfileManager.setActiveProfile(context, profile))
        controller.update()
        verify(engine, never()).seekTo(anyLong())
    }

    @Test fun clearedHistoryAndIncognitoInvalidateLoadedCheckpoints() {
        prepare()
        LiveResumeRepository.invalidate(profile)
        controller.update()
        prepare()
        IncognitoMode.setEnabled(context, true)
        controller.update()
        IncognitoMode.setEnabled(context, false)
        controller.update()
        verify(engine, never()).seekTo(anyLong())
    }

    @Test fun retiredPrivateQueueCannotRestoreOrStoreDvrProgress() {
        prepare()
        `when`(player.isPlaybackHistoryPrivate()).thenReturn(true)
        controller.update()
        assertTrue(controller.saveCheckpoint())
        assertTrue(recorded.isEmpty())
        verify(engine, never()).seekTo(anyLong())
        verify(engine, never()).seekToDefaultPosition()
        verify(repository, never()).clear(profile, item)
    }

    @Test fun rewoundPlaybackStoresAbsoluteTimeInsteadOfWindowRelativeProgress() {
        assertTrue(controller.saveCheckpoint())
        val point = requireNotNull(recorded.single())
        assertEquals(BROADCAST_START, point.presentationStartMs)
        assertEquals(BROADCAST_START + 530_000, point.positionTimeMs)
        window.windowStartTimeMs += 20_000
        assertEquals(10_000L, point.resolve(window))
    }

    @Test fun liveEdgeAndUnanchoredSourcesClearCheckpointsWithoutInventingAnchors() {
        position = window.defaultPositionMs
        assertTrue(controller.saveCheckpoint())
        assertNull(recorded.single())
        position = 30_000
        window.presentationStartTimeMs = C.TIME_UNSET
        assertTrue(controller.saveCheckpoint())
        assertNull(recorded.last())
        assertEquals(2, recorded.size)
    }

    @Test fun staticPlaybackKeepsOrdinaryProgressAndRemovesOldLiveState() {
        window.isDynamic = false
        window.liveConfiguration = null
        assertFalse(controller.saveCheckpoint())
        assertTrue(recorded.isEmpty())
        verify(repository).clear(profile, item)
    }

    @Test fun dynamicNonLiveMediaKeepsItsOrdinaryResumePosition() {
        window.liveConfiguration = null
        window.isDynamic = true
        controller.guardOnDemandResume(queue, profile)
        controller.update()
        assertFalse(controller.saveCheckpoint())
        verify(engine, never()).seekToDefaultPosition()
        verify(engine, never()).seekTo(anyLong())
    }

    private fun prepare() {
        val checkpoint = LiveResumeEntity(profile, 1, BROADCAST_START, BROADCAST_START + 530_000, BROADCAST_START + 600_000)
        controller.prepare(queue, PlaybackResumeState.Live(checkpoint, LiveResumeRepository.generation(profile)))
    }

    private fun setSource(url: String) {
        item = PlayQueueItem(
            StreamInfo(0, "live", url, "Live").apply {
                streamType = StreamType.LIVE_STREAM
                duration = -1
            }
        )
        queue = LocalMediaPlayQueue(listOf(item), 0)
        `when`(engine.currentMediaItem).thenReturn(MediaItem.fromUri(url).buildUpon().setTag(tag).build())
        currentItem = item
        controller.beginQueue(queue)
    }

    companion object {
        private const val BROADCAST_START = 1_800_000_000_000L
    }
}
