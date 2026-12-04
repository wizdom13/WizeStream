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
}
