/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import android.app.Application
import android.os.Looper
import androidx.media3.exoplayer.source.MediaSource
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.subjects.SingleSubject
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.playback.MediaSourceManager
import org.schabi.newpipe.player.playback.PlaybackListener

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class SourcePreparationPaginationTest {
    private var manager: MediaSourceManager? = null
    private var queue: IncompleteQueue? = null

    @Before
    fun useSynchronousSourceLookups() {
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
    }

    @After
    fun dispose() {
        manager?.dispose()
        queue?.dispose()
        RxJavaPlugins.reset()
    }

    @Test
    fun disablingSourcePreparationStillFetchesTheNextPageAndAllowsNext() {
        val first = RecordingItem("first")
        val second = RecordingItem("second")
        val third = RecordingItem("third")
        val playQueue = start(listOf(first), listOf(second, third), 0)
        settle()
        assertEquals(1, playQueue.fetchCount)
        assertEquals(3, playQueue.size())
        assertSame(first, playQueue.item)
        assertEquals(1, first.sourceRequests)
        assertEquals(0, second.sourceRequests)
        assertEquals(0, third.sourceRequests)

        playQueue.index = playQueue.index + 1
        settle()
        assertSame(second, playQueue.item)
        assertEquals(1, second.sourceRequests)
        assertEquals(0, third.sourceRequests)
    }

    @Test
    fun preparingTwoSourcesKeepsTheOriginalMetadataPaginationThreshold() {
        val first = RecordingItem("first")
        val second = RecordingItem("second")
        val third = RecordingItem("third")
        val playQueue = start(listOf(first, second), listOf(third), 2)
        settle()
        assertEquals(0, playQueue.fetchCount)
        assertEquals(1, first.sourceRequests)
        assertEquals(1, second.sourceRequests)

        playQueue.index = 1
        settle()
        assertEquals(1, playQueue.fetchCount)
        assertEquals(3, playQueue.size())
        assertSame(second, playQueue.item)
    }

    @Test
    fun selectionDuringSourceReplacementWaitsForTimelineCommit() {
        val result = SingleSubject.create<StreamInfo>()
        val second = RecordingItem("second", result)
        val playQueue = IncompleteQueue(listOf(RecordingItem("first"), second, RecordingItem("third")), emptyList())
        queue = playQueue
        playQueue.init()
        val selections = mutableListOf<PlayQueueItem>()
        val listener = object : PlaybackListener by NoPlayback {
            override fun onPlaybackSynchronize(item: PlayQueueItem, wasBlocked: Boolean) {
                selections.add(item)
            }
        }
        manager = MediaSourceManager(listener, playQueue) { 1 }
        settle()
        // SELECT crosses both the queue and manager dispatchers. Resolve the adjacent
        // source in the same turn so SELECT arrives while its replacement is in flight.
        playQueue.index = 1
        result.onError(IllegalStateException("offline"))
        settle()
        assertEquals(listOf<PlayQueueItem>(second), selections)
    }

    private fun start(firstPage: List<PlayQueueItem>, nextPage: List<PlayQueueItem>, ahead: Int): IncompleteQueue {
        val playQueue = IncompleteQueue(firstPage, nextPage)
        queue = playQueue
        playQueue.init()
        manager = MediaSourceManager(NoPlayback, playQueue) { ahead }
        return playQueue
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))

    private class IncompleteQueue(firstPage: List<PlayQueueItem>, private val nextPage: List<PlayQueueItem>) : PlayQueue(0, firstPage) {
        var fetchCount = 0
        private var complete = false
        override fun isComplete() = complete
        override fun fetch() {
            fetchCount++
            complete = true
            appendFromSource(nextPage)
        }
    }

    private class RecordingItem(name: String, private val result: Single<StreamInfo> = Single.never()) :
        PlayQueueItem(StreamInfoItem(0, "https://example.com/$name", name, StreamType.VIDEO_STREAM)) {
        var sourceRequests = 0
        override fun getStream(): Single<StreamInfo> {
            sourceRequests++
            // Keep source extraction pending so this tests queue pagination without network/decoders.
            return result
        }
    }

    private object NoPlayback : PlaybackListener {
        override fun isApproachingPlaybackEdge(timeToEndMillis: Long) = false
        override fun onPlaybackBlock() = Unit
        override fun onPlaybackUnblock(mediaSource: MediaSource) = Unit
        override fun onPlaybackSynchronize(item: PlayQueueItem, wasBlocked: Boolean) = Unit
        override fun sourceOf(item: PlayQueueItem, info: StreamInfo): MediaSource? = null
        override fun sourceOfLocal(item: PlayQueueItem): MediaSource? = null
        override fun onPlaybackShutdown() = Unit
        override fun onPlayQueueEdited() = Unit
    }
}
