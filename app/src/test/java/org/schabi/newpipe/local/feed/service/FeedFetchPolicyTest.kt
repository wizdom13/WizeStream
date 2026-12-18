/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed.service

import java.time.OffsetDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class FeedFetchPolicyTest {
    private val now = OffsetDateTime.parse("2026-11-01T17:00:00Z")
    private val zone = ZoneId.of("America/New_York")

    @Test
    fun calendarWindowUsesLocalMidnightAcrossDaylightSavingChange() {
        val today = FeedFetchPolicy(FeedFetchMode.TODAY, now, zone)
        assertEquals(OffsetDateTime.parse("2026-11-01T00:00:00-04:00"), today.cutoff)
        val yesterday = item("yesterday", today.cutoff!!.minusNanos(1))
        val midnight = item("midnight", today.cutoff)
        val afternoon = item("afternoon", now)
        assertEquals(listOf(midnight, afternoon), today.select(listOf(yesterday, midnight, afternoon)))
        assertEquals(
            OffsetDateTime.parse("2026-10-31T00:00:00-04:00"),
            FeedFetchPolicy(FeedFetchMode.TODAY_YESTERDAY, now, zone).cutoff
        )
        assertEquals("2026-10-26", FeedFetchPolicy(FeedFetchMode.WEEK, now, zone).cutoff!!.toLocalDate().toString())
        assertEquals("2026-10-03", FeedFetchPolicy(FeedFetchMode.MONTH, now, zone).cutoff!!.toLocalDate().toString())
    }

    @Test
    fun dateWindowRetainsLiveScheduledUndatedAndSyntheticDates() {
        val policy = FeedFetchPolicy(FeedFetchMode.TODAY, now, zone)
        val old = item("old", now.minusMonths(1))
        val live = item("live", now.minusMonths(1), StreamType.LIVE_STREAM)
        val scheduled = item("scheduled", null).apply { upcomingStatus = true }
        val explicitOldSchedule = item("old schedule", now.minusMonths(1)).apply { upcomingStatus = true }
        val unknown = item("unknown", null)
        val synthetic = item("synthetic", now.minusMonths(1)).apply { uploadDate = DateWrapper(now.minusMonths(1), true) }
        val future = item("future", now.plusDays(1))
        val input = listOf(old, live, scheduled, explicitOldSchedule, unknown, synthetic, future)
        assertEquals(input.drop(1), policy.select(input))
        assertEquals(null, FeedFetchPolicy.sourceDate(synthetic))
        assertEquals(null, unknown.uploadDate)
    }

    @Test
    fun latestIsUniqueAcrossTabsAndDoesNotMultiplyTheLimit() {
        val dated = (1..8).map { item("upload $it", now.minusDays(it.toLong())) }
        val secondService = item("upload 1", now, service = 3)
        val policy = FeedFetchPolicy(FeedFetchMode.LATEST_5, now, zone)
        assertEquals(listOf(secondService) + dated.take(4), policy.select(dated.reversed() + dated + secondService))
        assertEquals(10, FeedFetchPolicy(FeedFetchMode.LATEST_10, now, zone).select((1..40).map { item("$it", now) }).size)
        assertEquals(25, FeedFetchPolicy(FeedFetchMode.LATEST_25, now, zone).select((1..40).map { item("$it", now) }).size)
    }

    @Test
    fun latestCountsProtectedItemsThenDatedThenStableUndatedOrder() {
        val undated = item("unknown first", null)
        val undatedLast = item("unknown last", null)
        val dated = item("dated", now.minusDays(1))
        val live = item("live", null, StreamType.AUDIO_LIVE_STREAM)
        val upcoming = item("upcoming", null).apply { upcomingStatus = true }
        val result = FeedFetchPolicy(FeedFetchMode.LATEST_5, now, zone)
            .select(listOf(undated, dated, undatedLast, live, upcoming, item("excluded unknown", null)))
        assertEquals(listOf(live, upcoming, dated, undated, undatedLast), result)
    }

    @Test
    fun datedUploadsOutsideTheExistingAdmissionRangeDoNotConsumeLatestSlots() {
        val policy = FeedFetchPolicy(FeedFetchMode.LATEST_5, now, zone, now.minusWeeks(13))
        val expired = (1..5).map { item("expired $it", now.minusYears(1)) }
        val unknown = (1..5).map { item("unknown $it", null) }
        assertEquals(unknown, policy.select(expired + unknown))
        assertFalse(policy.reachedBoundary(expired, expired + unknown))
    }

    @Test
    fun existingPolicyPreservesOrderDuplicatesAndPreviouslyAcceptedDates() {
        val old = item("old", now.minusYears(1))
        val items = listOf(old, item("new", now), old, item("unknown", null))
        assertSame(items, FeedFetchPolicy(FeedFetchMode.EXISTING, now, zone).select(items))
        assertFalse(FeedFetchPolicy().reachedBoundary(listOf(old), items))
    }

    @Test
    fun aPinnedOldUploadOrUnknownDateCannotCertifyAnOldPage() {
        val policy = FeedFetchPolicy(FeedFetchMode.TODAY, now, zone)
        val old = item("old pin", now.minusYears(1))
        val recent = item("recent", now)
        assertFalse(policy.reachedBoundary(listOf(old, recent), listOf(old, recent)))
        assertFalse(policy.reachedBoundary(listOf(old, item("unknown", null)), listOf(old)))
        assertFalse(policy.reachedBoundary(emptyList(), listOf(old)))
        assertTrue(policy.reachedBoundary(listOf(old), listOf(old, recent)))
    }

    @Test
    fun latestBoundaryNeedsEnoughKnownDatesAndAnEntireOlderPage() {
        val policy = FeedFetchPolicy(FeedFetchMode.LATEST_5, now, zone)
        val recent = (1..5).map { item("$it", now.minusHours(it.toLong())) }
        val old = item("old", now.minusDays(1))
        assertFalse(policy.reachedBoundary(listOf(old), recent.take(3) + old))
        assertFalse(policy.reachedBoundary(recent, recent))
        assertTrue(policy.reachedBoundary(listOf(old), recent + old))
        assertFalse(policy.reachedBoundary(listOf(old), recent + item("scheduled", null).apply { upcomingStatus = true }))
    }

    @Test
    fun liveTabScheduleWinsOverSparseCopiesBeforeFilteringButNeverOverConfirmedLive() {
        val sparse = item("event", now.minusDays(20))
        val scheduled = item("event", now.plusHours(2)).apply { upcomingStatus = true }
        val delayed = item("event", now.plusHours(6)).apply { upcomingStatus = true }
        val active = item("event", null, StreamType.LIVE_STREAM)
        val ended = item("event", now, StreamType.POST_LIVE_STREAM)
        val policy = FeedFetchPolicy(FeedFetchMode.TODAY, now, zone)
        assertSame(scheduled, policy.select(listOf(sparse, scheduled)).single())
        assertSame(delayed, FeedFetchPolicy.preferSchedules(listOf(scheduled, delayed, sparse)).single())
        assertSame(active, FeedFetchPolicy.preferSchedules(listOf(active, scheduled)).single())
        assertSame(ended, FeedFetchPolicy.preferSchedules(listOf(scheduled, ended)).single())
    }

    private fun item(id: String, date: OffsetDateTime?, type: StreamType = StreamType.VIDEO_STREAM, service: Int = 0) = StreamInfoItem(service, id, id, type).apply {
        uploadDate = date?.let(::DateWrapper)
    }
}
