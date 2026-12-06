/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.OffsetDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.testUtil.TestDatabase

@RunWith(AndroidJUnit4::class)
class HistoryIndexedReaderTest {
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = TestDatabase.createReplacingNewPipeDatabase()
    }

    @After
    fun tearDown() {
        TestDatabase.closeReplacingNewPipeDatabase(database)
    }

    @Test
    fun indexedWindowsMatchCompleteSelectionAndAllFiveOrders() {
        val dao = database.streamHistoryDAO()
        val profile = "index-profile"
        val other = "other-index-profile"
        val start = OffsetDateTime.parse("2026-11-01T10:00:00Z")
        for (number in 1..215) {
            val id = database.streamDAO().insert(
                StreamEntity(
                    serviceId = 0,
                    url = "https://example.org/$number",
                    title = if (number % 2 == 0) "Épisode $number" else "Music $number",
                    streamType = if (number % 3 == 0) StreamType.AUDIO_STREAM else StreamType.VIDEO_STREAM,
                    duration = 120,
                    uploader = if (number % 5 == 0) "ÉDITION" else "Channel",
                    thumbnailUrl = "https://example.org/art/$number"
                )
            )
            dao.insert(StreamHistoryEntity(id, start.plusDays((number % 4).toLong()), (number % 3 + 1).toLong(), profile))
            if (number % 7 == 0) {
                dao.insert(StreamHistoryEntity(id, start.minusDays(1), 2, profile))
            }
            database.streamStateDAO().insert(StreamStateEntity(id, if (number % 2 == 0) 120_000 else 0, profile))
            database.streamStateDAO().insert(StreamStateEntity(id, 60_000, other))
            dao.insert(StreamHistoryEntity(id, start.plusDays(10), 99, other))
        }
        val reader = HistoryIndexedReader(dao, profile)
        val full = dao.getStatisticsForProfile(profile).blockingFirst()
        val criteria = listOf(
            HistorySelectionCriteria("", "", Long.MIN_VALUE, Long.MAX_VALUE),
            HistorySelectionCriteria("", "éDi", Long.MIN_VALUE, Long.MAX_VALUE),
            HistorySelectionCriteria("AUDIO,WATCHED", "", Long.MIN_VALUE, Long.MAX_VALUE),
            HistorySelectionCriteria("", "", start.toLocalDate().toEpochDay(), start.plusDays(1).toLocalDate().toEpochDay())
        )
        for (selection in criteria) {
            for (mode in listOf("LAST_PLAYED", "EARLIEST_PLAYED", "MOST_PLAYED", "LEAST_PLAYED", "TITLE")) {
                val expected = HistoryViewOptions.sort(full.filter(selection::matches), mode)
                val index = reader.readIndex(selection, mode).blockingGet()
                assertEquals(expected.size, index.size)
                val actual = (0 until index.size step 37).flatMap { offset ->
                    reader.readWindow(index, offset, 37).blockingGet().also {
                        assertTrue(it.size <= 37)
                    }
                }
                assertEquals(expected, actual)
                if (expected.isNotEmpty()) {
                    assertEquals(expected.first().latestAccessDate.toLocalDate(), index.dateAt(0))
                    assertEquals(0, index.positionOf(expected.first().streamId))
                }
            }
        }
    }

    @Test
    fun compactDateSelectionUsesLatestVisitAndFloorsNegativeUtcTimestamps() {
        val dao = database.streamHistoryDAO()
        val profile = "date-profile"
        val before = OffsetDateTime.parse("1969-12-31T23:59:59.999Z")
        val epoch = OffsetDateTime.parse("1970-01-01T00:00:00Z")
        val ids = (1..4).map { number ->
            database.streamDAO().insert(
                StreamEntity(
                    serviceId = 0,
                    url = "https://example.org/date/$number",
                    title = "Date stream $number",
                    streamType = StreamType.VIDEO_STREAM,
                    duration = 120,
                    uploader = "Channel",
                    thumbnailUrl = ""
                )
            )
        }
        dao.insert(StreamHistoryEntity(ids[0], before, 4, profile))
        dao.insert(StreamHistoryEntity(ids[1], before, 1, profile))
        dao.insert(StreamHistoryEntity(ids[1], epoch, 1, profile))
        dao.insert(StreamHistoryEntity(ids[2], before, 4, profile))
        dao.insert(StreamHistoryEntity(ids[2], epoch, 100, "other-profile"))
        dao.insert(StreamHistoryEntity(ids[3], before.minusDays(1), 2, profile))

        val reader = HistoryIndexedReader(dao, profile)
        val full = dao.getStatisticsForProfile(profile).blockingFirst()
        for (day in listOf(-2L, -1L, 0L)) {
            val selection = HistorySelectionCriteria("", "", day, day)
            for (mode in listOf("LAST_PLAYED", "EARLIEST_PLAYED", "MOST_PLAYED", "LEAST_PLAYED")) {
                val expected = HistoryViewOptions.sort(full.filter(selection::matches), mode)
                val index = reader.readIndex(selection, mode).blockingGet()
                assertEquals(expected.map { it.streamId }, index.windowIds(0, 10))
            }
        }
        val negative = HistorySelectionCriteria("", "", -1L, -1L)
        assertEquals(listOf(ids[0], ids[2]), reader.readIndex(negative, "MOST_PLAYED").blockingGet().windowIds(0, 10))
    }

    @Test
    fun chronologicalProjectionKeepsLatestVisitTiesAndProfileBoundaries() {
        val dao = database.streamHistoryDAO()
        val profile = "chronological-profile"
        val other = "chronological-other"
        val start = OffsetDateTime.parse("2026-11-01T10:00:00Z")
        val ids = (1..4).map { number ->
            database.streamDAO().insert(
                StreamEntity(
                    serviceId = 0,
                    url = "https://example.org/chronological/$number",
                    title = "Stream $number",
                    streamType = StreamType.VIDEO_STREAM,
                    duration = 120,
                    uploader = "Channel",
                    thumbnailUrl = "https://example.org/chronological/art/$number"
                )
            )
        }
        dao.insert(StreamHistoryEntity(ids[0], start, 1, profile))
        dao.insert(StreamHistoryEntity(ids[0], start.plusDays(2), 1, profile))
        dao.insert(StreamHistoryEntity(ids[1], start.plusDays(2), 1, profile))
        dao.insert(StreamHistoryEntity(ids[2], start.plusDays(1), 1, profile))
        dao.insert(StreamHistoryEntity(ids[2], start.plusDays(20), 1, other))
        dao.insert(StreamHistoryEntity(ids[3], start.plusDays(30), 1, other))
        val earliest = dao.getChronologicalIndexForProfile(profile, true).blockingGet()
        val latest = dao.getChronologicalIndexForProfile(profile, false).blockingGet()
        assertEquals(listOf(ids[2], ids[0], ids[1]), earliest.map { it.streamId })
        assertEquals(listOf(ids[0], ids[1], ids[2]), latest.map { it.streamId })
        assertEquals(start.plusDays(2).toInstant().toEpochMilli(), latest.first().latestAccessMillis)
        assertTrue(dao.getChronologicalIndexForProfile("missing-profile", false).blockingGet().isEmpty())
    }
}
