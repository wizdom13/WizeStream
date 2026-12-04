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

        FeedItemDateResolver.applyApproximateDates(listOf(first, second), fetchedAt)

        assertEquals(fetchedAt, first.uploadDate!!.offsetDateTime())
        assertEquals(fetchedAt.minusSeconds(1), second.uploadDate!!.offsetDateTime())
        assertTrue(first.uploadDate!!.isApproximation)
        assertTrue(second.uploadDate!!.isApproximation)
    }

    @Test
    fun `existing dates are preserved and undated regular uploads receive retention dates`() {
        val originalDate = DateWrapper(fetchedAt.minusDays(1))
        val datedShort = stream("https://youtube.com/shorts/dated", isShort = true).apply {
            uploadDate = originalDate
        }
        val regularVideo = stream("https://youtube.com/watch?v=regular", isShort = false)

        FeedItemDateResolver.applyApproximateDates(listOf(datedShort, regularVideo), fetchedAt)

        assertEquals(originalDate, datedShort.uploadDate)
        assertFalse(datedShort.uploadDate!!.isApproximation)
        assertEquals(fetchedAt, regularVideo.uploadDate!!.offsetDateTime())
        assertTrue(regularVideo.uploadDate!!.isApproximation)
        assertNull(regularVideo.textualUploadDate)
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

        FeedItemDateResolver.applyApproximateDates(
            listOf(newestVideo, oldestVideo, firstShort, secondShort),
            fetchedAt
        )

        // These are retention timestamps, not interpolated publication dates.
        assertEquals(fetchedAt, firstShort.uploadDate!!.offsetDateTime())
        assertEquals(fetchedAt.minusSeconds(1), secondShort.uploadDate!!.offsetDateTime())
        assertTrue(firstShort.uploadDate!!.isApproximation)
        assertNull(firstShort.textualUploadDate)
        assertEquals(fetchedAt.minusDays(1), newestVideo.uploadDate!!.offsetDateTime())
    }

    @Test
    fun `other services and live streams keep their existing date semantics`() {
        val otherService = StreamInfoItem(1, "https://example.com/audio", "Audio", StreamType.AUDIO_STREAM)
        val live = StreamInfoItem(0, "https://youtube.com/watch?v=live", "Live", StreamType.LIVE_STREAM)
        FeedItemDateResolver.applyApproximateDates(listOf(otherService, live), fetchedAt)
        assertNull(otherService.uploadDate)
        assertNull(live.uploadDate)
    }

    @Test
    fun `undated upcoming streams never receive a synthetic publication date`() {
        val upcoming = stream("https://youtube.com/watch?v=scheduled", isShort = false).apply {
            upcomingStatus = true
        }
        val ordinary = stream("https://youtube.com/watch?v=ordinary", isShort = false)
        FeedItemDateResolver.applyApproximateDates(listOf(upcoming, ordinary), fetchedAt)
        assertNull(upcoming.uploadDate)
        assertEquals(fetchedAt, ordinary.uploadDate!!.offsetDateTime())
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
