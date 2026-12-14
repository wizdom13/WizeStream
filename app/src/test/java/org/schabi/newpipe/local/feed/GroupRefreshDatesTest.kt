package org.schabi.newpipe.local.feed

import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class GroupRefreshDatesTest {
    private val now = OffsetDateTime.parse("2026-12-14T00:00:00Z")

    @Test
    fun channelTimestampIsPreservedWhenNoPlaylistsApply() {
        assertEquals(listOf(now), combineGroupRefreshDates(listOf(now), emptyList()))
    }

    @Test
    fun neverRefreshedPlaylistPreventsMisleadingGroupTimestamp() {
        assertEquals(listOf<OffsetDateTime?>(null), combineGroupRefreshDates(listOf(now), listOf(null)))
    }

    @Test
    fun oldestKnownDateWinsWhenPlaylistCoverageIsPresent() {
        assertEquals(listOf(now.minusDays(1)), combineGroupRefreshDates(listOf(now), listOf(now.minusDays(1))))
        assertEquals(listOf(now), combineGroupRefreshDates(listOf(null), listOf(now)))
        assertEquals(listOf<OffsetDateTime?>(null), combineGroupRefreshDates(listOf(null), emptyList()))
    }
}
