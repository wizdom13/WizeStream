/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasource

import android.app.Application
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.BaseMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.BandwidthMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueueItem

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ManagedSourceTimelineTest {
    @Test
    fun loadedSourcePublishesExactQueueOwnerThroughPreparationAndTimelineRefresh() {
        val item = lesson()
        val duplicate = lesson()
        val originalTag = LocalMediaItemTag.of(item)
        val resolvedItem = originalTag.asMediaItem().buildUpon()
            .setUri("file:///resolved/lesson.mp4")
            .setMediaId("resolved-lesson")
            .setMimeType("video/mp4")
            .build()
        val originalTimeline = SinglePeriodTimeline(8_000_000L, true, false, false, null, resolvedItem)
        val child = TestSource(resolvedItem, originalTimeline)
        val managed = LoadedMediaSource(child, originalTag, item, Long.MAX_VALUE)

        assertEquals(item.url, managed.mediaItem.localConfiguration!!.uri.toString())
        val initial = checkNotNull(managed.initialTimeline)
        val initialItem = initial.getWindow(0, Timeline.Window()).mediaItem
        assertOwner(managed, item, duplicate, initialItem)
        assertEquals(resolvedItem.mediaId, initialItem.mediaId)
        assertEquals(resolvedItem.localConfiguration!!.uri, initialItem.localConfiguration!!.uri)
        assertEquals("video/mp4", initialItem.localConfiguration!!.mimeType)
        assertEquals(originalTimeline.getUidOfPeriod(0), initial.getUidOfPeriod(0))

        val published = mutableListOf<Timeline>()
        val caller = MediaSource.MediaSourceCaller { _, sourceTimeline -> published.add(sourceTimeline) }
        managed.prepareSource(caller, PlayerId.UNSET, mock(BandwidthMeter::class.java))
        try {
            val ready = published.single()
            val readyWindow = ready.getWindow(0, Timeline.Window())
            assertOwner(managed, item, duplicate, readyWindow.mediaItem)
            assertSame(
                managed.mediaItem.localConfiguration!!.tag,
                readyWindow.mediaItem.localConfiguration!!.tag
            )
            assertEquals(resolvedItem.localConfiguration!!.uri, readyWindow.mediaItem.localConfiguration!!.uri)
            assertEquals(8_000_000L, readyWindow.durationUs)
            assertTrue(readyWindow.isSeekable)
            assertFalse(readyWindow.isDynamic)

            val updated = resolvedItem.buildUpon().setUri("file:///resolved/updated.mp4").build()
            val refresh = SinglePeriodTimeline(9_000_000L, true, false, false, null, updated)
            child.publish(refresh)
            val refreshed = published.last()
            val refreshedWindow = refreshed.getWindow(0, Timeline.Window())
            assertOwner(managed, item, duplicate, refreshedWindow.mediaItem)
            assertSame(readyWindow.mediaItem.localConfiguration!!.tag, refreshedWindow.mediaItem.localConfiguration!!.tag)
            assertEquals(updated.localConfiguration!!.uri, refreshedWindow.mediaItem.localConfiguration!!.uri)
            assertEquals(9_000_000L, refreshedWindow.durationUs)
            assertEquals(refresh.getUidOfPeriod(0), refreshed.getUidOfPeriod(0))
        } finally {
            managed.releaseSource(caller)
        }
    }

    @Test
    fun unrelatedLocalTimelineDoesNotAcquireAnotherQueueItemsOwner() {
        val item = lesson()
        val unrelated = lesson()
        val tag = LocalMediaItemTag.of(item)
        val unrelatedItem = LocalMediaItemTag.of(unrelated).asMediaItem()
        val timeline = SinglePeriodTimeline(8_000_000L, true, false, false, null, unrelatedItem)
        val source = LoadedMediaSource(TestSource(unrelatedItem, timeline), tag, item, Long.MAX_VALUE)
        val window = checkNotNull(source.initialTimeline).getWindow(0, Timeline.Window())
        assertSame(unrelatedItem, window.mediaItem)
        val actualTag = MediaItemTag.from(window.mediaItem).orElseThrow()
        assertSame(unrelated, (actualTag as LocalMediaItemTag).item)
        assertFalse(actualTag.getMaybeExtras(ManagedMediaSource::class.java).isPresent)
    }

    private fun assertOwner(
        managed: LoadedMediaSource,
        selected: PlayQueueItem,
        duplicate: PlayQueueItem,
        mediaItem: MediaItem
    ) {
        val tag = MediaItemTag.from(mediaItem).orElseThrow()
        val owner = tag.getMaybeExtras(ManagedMediaSource::class.java).orElseThrow()
        assertSame(managed, owner)
        assertTrue(owner.isStreamEqual(selected))
        assertFalse(owner.isStreamEqual(duplicate))
        assertSame(selected, (tag as LocalMediaItemTag).item)
    }

    private fun lesson() = PlayQueueItem.localMedia(
        "Lesson", "file:///lesson.mp4", 8, null, null, null, "video/mp4", -1, true, null
    )

    private class TestSource(
        private val item: MediaItem,
        private val initial: Timeline
    ) : BaseMediaSource() {
        override fun getMediaItem(): MediaItem = item
        override fun getInitialTimeline(): Timeline = initial
        override fun prepareSourceInternal(mediaTransferListener: TransferListener?) = refreshSourceInfo(initial)
        override fun releaseSourceInternal() = Unit
        override fun maybeThrowSourceInfoRefreshError() = Unit
        override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod = error("Timeline-only fixture must not create media periods")
        override fun releasePeriod(mediaPeriod: MediaPeriod) = Unit

        fun publish(timeline: Timeline) = refreshSourceInfo(timeline)
    }
}
