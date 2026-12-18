/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed.service

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.channel.ChannelTabInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class ScheduledLiveFeedSupplementTest {
    @Test
    fun onlyRegularYoutubeWithBothUpcomingAndLiveEnabledUsesTheSupplement() {
        val regular = SubscriptionEntity.YOUTUBE_MODE_REGULAR
        assertTrue(ScheduledLiveFeedSupplement.enabled(0, regular, true, true))
        assertFalse(ScheduledLiveFeedSupplement.enabled(0, regular, false, true))
        assertFalse(ScheduledLiveFeedSupplement.enabled(0, regular, true, false))
        assertFalse(ScheduledLiveFeedSupplement.enabled(1, regular, true, true))
        assertFalse(ScheduledLiveFeedSupplement.enabled(0, SubscriptionEntity.YOUTUBE_MODE_MUSIC, true, true))
        assertFalse(ScheduledLiveFeedSupplement.enabled(0, SubscriptionEntity.YOUTUBE_MODE_ALL, true, true))
    }

    @Test
    fun mergePreservesRssAndPrefersExplicitScheduleWithoutAddingOldBroadcasts() {
        val sparse = item("scheduled")
        val upload = item("upload")
        val scheduled = item("scheduled", true)
        val undated = item("undated", true)
        val live = item("live", false, StreamType.LIVE_STREAM)
        val completed = item("upload", false)
        val merged = ScheduledLiveFeedSupplement.merge(
            listOf(sparse, upload),
            listOf(scheduled, undated, live, completed, item("old", false))
        )
        assertEquals(listOf(scheduled, upload, undated, live), merged)
        assertSame(scheduled, merged.first())
        assertEquals(false, upload.upcomingStatus)
    }

    @Test
    fun explicitEndedBroadcastsReplaceStaleLiveTypesWithoutAddingOrdinaryOldVideos() {
        val staleVideo = item("video", false, StreamType.LIVE_STREAM)
        val staleAudio = item("audio", true, StreamType.AUDIO_LIVE_STREAM)
        val encoded = item("video", false, StreamType.VIDEO_STREAM)
        val endedAudio = item("audio", null, StreamType.POST_LIVE_AUDIO_STREAM)
        val endedOutsideRss = item("recent", null, StreamType.POST_LIVE_STREAM)
        val ordinaryOld = item("old", false, StreamType.VIDEO_STREAM)

        val merged = ScheduledLiveFeedSupplement.merge(
            listOf(staleVideo, staleAudio),
            listOf(encoded, endedAudio, endedOutsideRss, ordinaryOld)
        )

        assertEquals(listOf(encoded, endedAudio, endedOutsideRss), merged)
        assertEquals(false, endedAudio.upcomingStatus)
        assertEquals(false, endedOutsideRss.upcomingStatus)
        assertEquals(StreamType.VIDEO_STREAM, merged.first().streamType)
    }

    @Test
    fun noExtraRequestsAfterCancellationOrWithUnverifiedChannelAndFailuresKeepRss() {
        val rss = listOf(item("upload"))
        val errors = mutableListOf<Throwable>()
        val channel = "https://www.youtube.com/channel/UCabcdefghijklmnopqrstuv"
        assertSame(rss, ScheduledLiveFeedSupplement.load(rss, channel, { false }, errors) { error("Cancelled request") })
        assertSame(rss, ScheduledLiveFeedSupplement.load(rss, "https://example.com/channel", { true }, errors) { error("Unverified channel") })
        assertTrue(errors.isEmpty())
        var calls = 0
        val result = ScheduledLiveFeedSupplement.load(rss, channel, { true }, errors) { tab ->
            calls++
            assertEquals("$channel/streams", tab.url)
            throw IOException("Network unavailable")
        }
        assertEquals(1, calls)
        assertSame(rss, result)
        assertEquals(1, errors.size)
    }

    @Test
    fun successfulLivePageAddsScheduledItemsButCancellationAfterFetchDiscardsThem() {
        val rss = listOf(item("upload"))
        val scheduled = item("scheduled", true)
        val errors = mutableListOf<Throwable>()
        val channel = "https://www.youtube.com/channel/UCabcdefghijklmnopqrstuv"
        var eligible = true
        fun load(cancelAfterFetch: Boolean) = ScheduledLiveFeedSupplement.load(rss, channel, { eligible }, errors) { tab ->
            ChannelTabInfo(0, tab).apply {
                relatedItems = listOf(scheduled)
                if (cancelAfterFetch) eligible = false
            }
        }
        assertEquals(listOf(rss.single(), scheduled), load(false))
        assertSame(rss, load(true))
        assertTrue(errors.isEmpty())
    }

    @Test
    fun canonicalSubscriptionBacksUpAnRssHandleWithoutReplacingAValidFeedId() {
        val canonical = "https://www.youtube.com/channel/UCabcdefghijklmnopqrstuv"
        val handle = "https://www.youtube.com/@example"
        assertEquals(canonical, ScheduledLiveFeedSupplement.channelUrl(handle, canonical))
        assertEquals(canonical, ScheduledLiveFeedSupplement.channelUrl(canonical, handle))
    }

    private fun item(id: String, upcoming: Boolean? = null, type: StreamType = StreamType.VIDEO_STREAM) = StreamInfoItem(0, "https://www.youtube.com/watch?v=$id", id, type).apply {
        upcomingStatus = upcoming
    }
}
