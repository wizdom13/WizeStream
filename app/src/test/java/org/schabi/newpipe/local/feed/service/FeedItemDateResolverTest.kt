package org.schabi.newpipe.local.feed.service

import java.time.OffsetDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class FeedItemDateResolverTest {
    private val fetchedAt = OffsetDateTime.of(2026, 9, 8, 12, 0, 0, 0, ZoneOffset.UTC)

    @Test
    fun `undated shorts receive ordered approximate first seen dates`() {
        val first = stream("https://youtube.com/shorts/first", isShort = true)
        val second = stream("https://youtube.com/shorts/second", isShort = true)

        val result = FeedItemDateResolver.forFeed(listOf(first, second), fetchedAt)

        assertEquals(fetchedAt, result[0].uploadDate!!.offsetDateTime())
        assertEquals(fetchedAt.minusSeconds(1), result[1].uploadDate!!.offsetDateTime())
        assertTrue(result[0].uploadDate!!.isApproximation)
        assertTrue(result[1].uploadDate!!.isApproximation)
    }

    @Test
    fun `existing dates are preserved and undated regular uploads receive retention dates`() {
        val originalDate = DateWrapper(fetchedAt.minusDays(1))
        val datedShort = stream("https://youtube.com/shorts/dated", isShort = true).apply {
            uploadDate = originalDate
        }
        val regularVideo = stream("https://youtube.com/watch?v=regular", isShort = false)

        val result = FeedItemDateResolver.forFeed(listOf(datedShort, regularVideo), fetchedAt)

        assertEquals(originalDate, result[0].uploadDate)
        assertFalse(result[0].uploadDate!!.isApproximation)
        assertEquals(fetchedAt, result[1].uploadDate!!.offsetDateTime())
        assertTrue(result[1].uploadDate!!.isApproximation)
        assertNull(result[1].textualUploadDate)
    }

    @Test
    fun `regular channel dates do not invent publication dates for shorts`() {
        val newestVideo = stream("https://youtube.com/watch?v=newest", isShort = false).apply {
            uploadDate = DateWrapper(fetchedAt.minusDays(1))
        }
        val oldestVideo = stream("https://youtube.com/watch?v=oldest", isShort = false).apply {
            uploadDate = DateWrapper(fetchedAt.minusDays(11))
        }
        val firstShort = stream("https://youtube.com/shorts/first", isShort = true)
        val secondShort = stream("https://youtube.com/shorts/second", isShort = true)

        val result = FeedItemDateResolver.forFeed(
            listOf(newestVideo, oldestVideo, firstShort, secondShort),
            fetchedAt
        )

        // These are retention timestamps, not interpolated publication dates.
        assertEquals(fetchedAt, result[2].uploadDate!!.offsetDateTime())
        assertEquals(fetchedAt.minusSeconds(1), result[3].uploadDate!!.offsetDateTime())
        assertTrue(result[2].uploadDate!!.isApproximation)
        assertNull(result[2].textualUploadDate)
        assertEquals(fetchedAt.minusDays(1), result[0].uploadDate!!.offsetDateTime())
    }

    @Test
    fun `other services and live streams keep their existing date semantics`() {
        val otherService = StreamInfoItem(1, "https://example.com/audio", "Audio", StreamType.AUDIO_STREAM)
        val live = StreamInfoItem(0, "https://youtube.com/watch?v=live", "Live", StreamType.LIVE_STREAM)
        val result = FeedItemDateResolver.forFeed(listOf(otherService, live), fetchedAt)
        assertNull(result[0].uploadDate)
        assertNull(result[1].uploadDate)
    }

    @Test
    fun `undated upcoming streams never receive a synthetic publication date`() {
        val upcoming = stream("https://youtube.com/watch?v=scheduled", isShort = false).apply {
            upcomingStatus = true
        }
        val ordinary = stream("https://youtube.com/watch?v=ordinary", isShort = false)
        val result = FeedItemDateResolver.forFeed(listOf(upcoming, ordinary), fetchedAt)
        assertNull(result[0].uploadDate)
        assertEquals(fetchedAt, result[1].uploadDate!!.offsetDateTime())
    }

    @Test
    fun repeatedFeedRefreshLeavesCachedChannelMetadataUntouched() {
        val cached = stream("https://youtube.com/watch?v=sparse", isShort = true).apply {
            textualUploadDate = "Starts soon"
            uploaderId = "channel"
            setRequiresMembership(true)
        }
        val scheduled = stream("https://youtube.com/watch?v=future", isShort = false).apply {
            upcomingStatus = true
            uploadDate = DateWrapper(fetchedAt.plusHours(2))
        }
        val channel = listOf(cached, scheduled)
        repeat(2) {
            val now = fetchedAt.plusMinutes(it.toLong())
            val feed = FeedItemDateResolver.forFeed(channel, now)
            assertNull(cached.uploadDate)
            assertEquals("Starts soon", cached.textualUploadDate)
            assertEquals(now, feed.first().uploadDate!!.offsetDateTime())
            assertNull(feed.first().textualUploadDate)
            assertEquals("channel", feed.first().uploaderId)
            assertTrue(feed.first().isShortFormContent)
            assertTrue(feed.first().requiresMembership())
            assertEquals(fetchedAt.plusHours(2), feed.last().uploadDate!!.offsetDateTime())
        }
    }

    private fun stream(url: String, isShort: Boolean) = StreamInfoItem(
        0,
        url,
        "Title",
        StreamType.VIDEO_STREAM
    ).apply {
        setShortFormContent(isShort)
    }
}
