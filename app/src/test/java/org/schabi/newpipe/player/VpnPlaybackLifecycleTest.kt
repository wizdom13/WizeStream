/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.app.Application
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.Timeline
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.BaseMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.BandwidthMeter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.MockedStatic
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doNothing
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers
import org.schabi.newpipe.download.DownloadedStreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.network.VpnNetworkPolicy
import org.schabi.newpipe.player.helper.AudioReactor
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.mediaitem.PlaceholderTag
import org.schabi.newpipe.player.mediaitem.StreamInfoTag
import org.schabi.newpipe.player.mediasource.LoadedMediaSource
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.playqueue.SinglePlayQueue
import org.schabi.newpipe.player.radio.RadioNowPlayingController
import org.schabi.newpipe.player.recovery.QueueRecoveryController

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class VpnPlaybackLifecycleTest {
    private var blocked = true
    private lateinit var policy: MockedStatic<VpnNetworkPolicy>

    @Before
    fun setUp() {
        policy = mockStatic(VpnNetworkPolicy::class.java)
        val isBlocked = VpnNetworkPolicy::class.java.getMethod("isBlocked")
        policy.`when`<Boolean> { isBlocked.invoke(null) }.thenAnswer { blocked }
    }

    @After
    fun tearDown() = policy.close()

    @Test
    fun downloadedCopiesRemainLocalThroughTheLoadedSourceWrapperAndCaptionMerge() {
        val item = onlineItem("https://www.youtube.com/watch?v=abcdefghijk")
        for (uri in listOf("content://downloads/verified.mp4", "file:///private/verified.mp4")) {
            val downloaded = downloaded(item, uri)
            val source = child(StreamInfoTag.of(downloaded), uri)
            val merged = MergingMediaSource(true, source, child(StreamInfoTag.of(downloaded), "file:///private/caption.vtt"))
            val loaded = LoadedMediaSource(merged, StreamInfoTag.of(downloaded), item, Long.MAX_VALUE)

            assertEquals(item.url, loaded.mediaItem.localConfiguration!!.uri.toString())
            assertFalse(VpnPlaybackPolicy.requiresNetwork(loaded.mediaItem))
        }
    }

    @Test
    fun copiedMetadataMustMatchTheChildSourceAndItsQueueOwner() {
        val owner = onlineItem("https://www.youtube.com/watch?v=abcdefghijk")
        val info = downloaded(owner, "content://downloads/verified.mp4")
        val tag = StreamInfoTag.of(info)
        assertTrue(VpnPlaybackPolicy.requiresNetwork(loaded(onlineItem("https://www.youtube.com/watch?v=lmnopqrstuv"), tag, info.copyUri)))
        assertTrue(VpnPlaybackPolicy.requiresNetwork(loaded(owner, tag, "content://downloads/different.mp4")))
        assertTrue(VpnPlaybackPolicy.requiresNetwork(loaded(owner, tag, "https://media.example/stream.mp4")))
        val differentInfo = downloaded(owner, info.copyUri)
        val stale = LoadedMediaSource(child(StreamInfoTag.of(differentInfo), info.copyUri), tag, owner, Long.MAX_VALUE)
        assertTrue(VpnPlaybackPolicy.requiresNetwork(stale.mediaItem))

        // Canonical aliases refer to the same verified source, not an unrelated queue entry.
        val alias = onlineItem("https://youtu.be/abcdefghijk")
        assertFalse(VpnPlaybackPolicy.requiresNetwork(loaded(alias, tag, info.copyUri)))
    }

    @Test
    fun preparedChildTimelineKeepsTheCopyLocalWhenMedia3DropsTheWrapperExtra() {
        val owner = onlineItem()
        val info = downloaded(owner, "content://downloads/prepared.mp4")
        val tag = StreamInfoTag.of(info)
        val childItem = tag.asMediaItem().buildUpon().setUri(info.copyUri).build()
        val loaded = LoadedMediaSource(PublishingSource(childItem), tag, owner, Long.MAX_VALUE)
        var published: Timeline? = null
        val caller = MediaSource.MediaSourceCaller { _, timeline -> published = timeline }
        loaded.prepareSource(caller, PlayerId.UNSET, mock(BandwidthMeter::class.java))
        try {
            val current = requireNotNull(published).getWindow(0, Timeline.Window()).mediaItem
            assertSame(childItem, current)
            assertNull(MediaItemTag.from(current).get().getMaybeExtras(LoadedMediaSource::class.java).orElse(null))
            assertFalse(VpnPlaybackPolicy.requiresNetwork(current))
            val fixture = fixture().apply { this.current = current }
            fixture.player.onPlaybackStateChanged(Media3Player.STATE_READY)
            assertTrue(fixture.playWhenReady)
            verify(fixture.engine, never()).pause()
        } finally {
            loaded.releaseSource(caller)
        }
    }

    @Test
    fun directLocalFilesAreAllowedButRadioTvAndUnverifiedContentUrisAreNotExempt() {
        val local = PlayQueueItem.localMedia("Local", "content://media/video/12", 60, null, null, null, "video/mp4", 12, true, null)
        val radio = PlayQueueItem.radioStation("Radio", "https://radio.example/live", null, false, null)
        val tv = PlayQueueItem.liveTv("TV", "https://tv.example/live.m3u8", null, null, null)

        assertFalse(VpnPlaybackPolicy.requiresNetwork(loaded(local, LocalMediaItemTag.of(local), local.url)))
        assertTrue(VpnPlaybackPolicy.requiresNetwork(loaded(radio, LocalMediaItemTag.of(radio), radio.url)))
        assertTrue(VpnPlaybackPolicy.requiresNetwork(loaded(tv, LocalMediaItemTag.of(tv), tv.url)))
        assertTrue(VpnPlaybackPolicy.requiresNetwork(MediaItem.fromUri("content://unverified/video")))
    }

    @Test
    fun firstReadyNetworkSourcePausesEvenBeforeQueueMetadataOrAudioFocusOwnerExists() {
        val fixture = fixture()
        fixture.current = PlaceholderTag.EMPTY.asMediaItem()
        fixture.player.onPlayWhenReadyChanged(true, Media3Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        assertTrue(fixture.playWhenReady)
        fixture.current = remoteSource()
        val readyStates = mutableListOf<Boolean>()
        doAnswer {
            readyStates += fixture.playWhenReady
            null
        }.`when`(fixture.state).onPlaybackStateChanged(Media3Player.STATE_READY)

        fixture.player.onPlaybackStateChanged(Media3Player.STATE_READY)

        assertFalse(fixture.playWhenReady)
        assertEquals(listOf(false), readyStates)
        verify(fixture.engine).pause()
        verify(fixture.player).saveStreamProgressState()
    }

    @Test
    fun initialUnresolvedPlaybackCanBecomeADownloadedCopyWithoutLosingPlayIntent() {
        val fixture = fixture()
        fixture.player.onPlayWhenReadyChanged(true, Media3Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        val item = onlineItem()
        val info = downloaded(item, "content://downloads/current.mp4")
        fixture.current = loaded(item, StreamInfoTag.of(info), info.copyUri)

        fixture.player.onMediaItemTransition(fixture.current, Media3Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        fixture.player.onPlaybackStateChanged(Media3Player.STATE_READY)
        fixture.player.onEvents(fixture.engine, events(Media3Player.EVENT_TIMELINE_CHANGED))

        assertTrue(fixture.playWhenReady)
        verify(fixture.engine, never()).pause()
    }

    @Test
    fun sourceReplacementAndQueueTransitionCannotReuseThePreviousCopyExemption() {
        val fixture = fixture()
        val item = onlineItem()
        val info = downloaded(item, "content://downloads/current.mp4")
        fixture.current = loaded(item, StreamInfoTag.of(info), info.copyUri)
        ReflectionHelpers.setField(fixture.player, "activeItem", item)
        fixture.player.onPlaybackStateChanged(Media3Player.STATE_READY)
        assertTrue(fixture.playWhenReady)

        // A failed local copy falls back to online media for the very same queue item.
        fixture.current = loaded(item, StreamInfoTag.of(streamInfo(item.url)), "https://media.example/current.mp4")
        fixture.player.onEvents(fixture.engine, events(Media3Player.EVENT_TIMELINE_CHANGED))
        assertFalse(fixture.playWhenReady)

        // The next item arrives before the old presentation/queue metadata catches up.
        fixture.playWhenReady = true
        fixture.current = remoteSource("https://www.youtube.com/watch?v=lmnopqrstuv")
        fixture.player.onMediaItemTransition(fixture.current, Media3Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        assertFalse(fixture.playWhenReady)
        verify(fixture.engine, times(2)).pause()
    }

    @Test
    fun transportAllowsTheCurrentCopyAndRejectsTheOnlineSource() {
        val fixture = fixture()
        val audio = mock(AudioReactor::class.java)
        ReflectionHelpers.setField(fixture.player, "activeAudioReactor", audio)
        val item = onlineItem()
        ReflectionHelpers.setField(fixture.player, "activePlayQueue", SinglePlayQueue(item))
        ReflectionHelpers.setField(fixture.player, "activeItem", item)
        val info = downloaded(item, "file:///private/copy.mp4")
        fixture.current = loaded(item, StreamInfoTag.of(info), info.copyUri)
        fixture.playWhenReady = false

        fixture.player.play()

        verify(fixture.engine).play()
        verify(audio).requestAudioFocus()
        fixture.current = remoteSource()
        fixture.player.play()
        verify(fixture.engine).play()
        verify(audio).requestAudioFocus()
    }

    @Test
    fun policyOffAndRetiredEngineEventsDoNotPauseTheActivePlayer() {
        val fixture = fixture()
        fixture.current = remoteSource()
        blocked = false
        fixture.player.onPlaybackStateChanged(Media3Player.STATE_READY)
        assertTrue(fixture.playWhenReady)

        blocked = true
        fixture.player.onEvents(mock(ExoPlayer::class.java), events(Media3Player.EVENT_TIMELINE_CHANGED))
        assertTrue(fixture.playWhenReady)
        fixture.player.onEvents(fixture.engine, events(Media3Player.EVENT_TIMELINE_CHANGED))
        assertFalse(fixture.playWhenReady)
        verify(fixture.engine).pause()
    }

    private fun fixture(): Fixture {
        // Keep actual Player callback dispatch and transport; unrelated UI/history owners are
        // bounded collaborators, and the engine records the commands without decoding media.
        val player = mock(Player::class.java, CALLS_REAL_METHODS)
        val engine = mock(ExoPlayer::class.java)
        val state = mock(PlayerStateController::class.java)
        val fixture = Fixture(player, engine, state)
        doAnswer { fixture.current }.`when`(engine).currentMediaItem
        doAnswer { fixture.playWhenReady }.`when`(engine).playWhenReady
        doAnswer {
            fixture.playWhenReady = false
            null
        }.`when`(engine).pause()
        doAnswer {
            fixture.playWhenReady = true
            null
        }.`when`(engine).play()
        doReturn(Media3Player.STATE_READY).`when`(engine).playbackState
        doNothing().`when`(player).saveStreamProgressState()
        ReflectionHelpers.setField(player, "appContext", RuntimeEnvironment.getApplication())
        ReflectionHelpers.setField(player, "media3Player", engine)
        ReflectionHelpers.setField(player, "stateController", state)
        ReflectionHelpers.setField(player, "finiteRepeats", FiniteRepeats())
        ReflectionHelpers.setField(player, "errorController", mock(PlayerErrorController::class.java))
        ReflectionHelpers.setField(player, "streamController", mock(PlayerStreamController::class.java))
        ReflectionHelpers.setField(player, "audioController", mock(PlayerAudioController::class.java))
        ReflectionHelpers.setField(player, "historyController", mock(PlayerHistoryController::class.java))
        ReflectionHelpers.setField(player, "media3ListenerController", mock(PlayerMedia3ListenerController::class.java))
        ReflectionHelpers.setField(player, "radioNowPlayingController", mock(RadioNowPlayingController::class.java))
        ReflectionHelpers.setField(player, "queueRecovery", mock(QueueRecoveryController::class.java))
        ReflectionHelpers.setField(player, "transportController", PlayerTransportController(player, mock(SleepTimerPlaybackController::class.java)))
        return fixture
    }

    private class Fixture(val player: Player, val engine: ExoPlayer, val state: PlayerStateController) {
        var current: MediaItem? = null
        var playWhenReady = true
    }

    private class PublishingSource(private val item: MediaItem) : BaseMediaSource() {
        override fun getMediaItem(): MediaItem = item
        override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
            refreshSourceInfo(SinglePeriodTimeline(60_000_000, true, false, false, null, item))
        }
        override fun maybeThrowSourceInfoRefreshError() = Unit
        override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod = error("The fixture only prepares the real source timeline")
        override fun releasePeriod(mediaPeriod: MediaPeriod) = Unit
        override fun releaseSourceInternal() = Unit
    }

    private fun events(event: Int): Media3Player.Events = Media3Player.Events(FlagSet.Builder().add(event).build())

    private fun streamInfo(url: String): StreamInfo = StreamInfo(0, url, url, "Fixture").apply { streamType = StreamType.VIDEO_STREAM }

    private fun onlineItem(url: String = "https://www.youtube.com/watch?v=abcdefghijk"): PlayQueueItem = PlayQueueItem(streamInfo(url))

    private fun downloaded(item: PlayQueueItem, uri: String): DownloadedStreamInfo = DownloadedStreamInfo(uri, item.serviceId, item.url, item.title).apply {
        streamType = StreamType.VIDEO_STREAM
    }

    private fun child(tag: MediaItemTag, uri: String): MediaSource = ProgressiveMediaSource.Factory(DataSource.Factory { ByteArrayDataSource(byteArrayOf(0)) })
        .createMediaSource(tag.asMediaItem().buildUpon().setUri(uri).build())

    private fun loaded(owner: PlayQueueItem, tag: MediaItemTag, uri: String): MediaItem = LoadedMediaSource(child(tag, uri), tag, owner, Long.MAX_VALUE).mediaItem

    private fun remoteSource(url: String = "https://www.youtube.com/watch?v=abcdefghijk"): MediaItem = loaded(
        onlineItem(url),
        StreamInfoTag.of(streamInfo(url)),
        "https://media.example/stream.mp4"
    )
}
