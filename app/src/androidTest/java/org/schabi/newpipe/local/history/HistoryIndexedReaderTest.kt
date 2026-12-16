/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.recovery.QueueSnapshot
import org.schabi.newpipe.profiles.ProfileManager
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
    fun radioHistorySelectionKeepsOnlyRadioFromTheCurrentProfile() {
        val profile = "radio-history"
        val other = "other-radio-history"
        val date = OffsetDateTime.parse("2026-11-01T10:00:00Z")
        val dao = database.streamHistoryDAO()
        fun record(service: Int, name: String, owner: String): Long {
            val id = database.streamDAO().insert(
                StreamEntity(
                    serviceId = service,
                    url = "https://example.org/$name",
                    title = name,
                    streamType = StreamType.AUDIO_LIVE_STREAM,
                    duration = -1,
                    uploader = "Station"
                )
            )
            dao.insert(StreamHistoryEntity(id, date, 1, owner))
            return id
        }
        val radio = record(PlayQueueItem.RADIO_SERVICE_ID, "Radio", profile)
        record(0, "NonRadio", profile)
        record(PlayQueueItem.RADIO_SERVICE_ID, "OtherProfile", other)
        val reader = HistoryIndexedReader(dao, profile)
        val criteria = HistorySelectionCriteria("", "", Long.MIN_VALUE, Long.MAX_VALUE, true)
        val selection = reader.readIndex(criteria, "LAST_PLAYED").blockingGet()
        assertEquals(1, selection.size)
        assertEquals(radio, selection.idAt(0))
        assertEquals(listOf(radio), reader.readWindow(selection, 0, 100).blockingGet().map { it.streamId })
    }

    @Test
    fun startupAndBidirectionalPagingPreserveSelectionAndRejectStaleMembership() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val profile = ProfileManager.getActiveProfileId(instrumentation.targetContext)
        val dao = database.streamHistoryDAO()
        val start = OffsetDateTime.parse("2026-11-01T10:00:00Z")
        val ids = (0 until 450).map { row ->
            val id = database.streamDAO().insert(
                StreamEntity(
                    serviceId = 0,
                    url = "https://example.org/history/$row",
                    title = "Item $row",
                    streamType = StreamType.VIDEO_STREAM,
                    duration = 100,
                    uploader = "Fixture"
                )
            )
            dao.insert(StreamHistoryEntity(id, start.minusSeconds(row.toLong()), 1, profile))
            id
        }
        val reader = HistoryIndexedReader(dao, profile)
        val all = HistorySelectionCriteria("", "", Long.MIN_VALUE, Long.MAX_VALUE)
        val index = reader.readIndex(all, "LAST_PLAYED").blockingGet()
        val queue = reader.startQueue(index, 225).blockingGet()
        assertEquals(200, queue.size())
        assertEquals(100, queue.index)
        assertEquals("https://example.org/history/225", queue.item!!.url)
        val checkpoint = requireNotNull(QueueSnapshot.capture(queue, "history", 12_345, 1000))
        assertEquals(450, checkpoint.displaySize)
        assertEquals(225, checkpoint.displayIndex)
        assertEquals(1, checkpoint.entries.size)
        val restored = QueueSnapshot.parse(checkpoint.json()).restore(dao, profile)
        assertEquals(200, restored.size())
        assertEquals(queue.item!!.url, restored.item!!.url)
        assertEquals(12_345L, restored.item!!.recoveryPosition)
        restored.move(restored.index, restored.index + 1)
        assertNull(QueueSnapshot.capture(restored, "edited", 12_345, 1000))
        restored.dispose()
        assertThrows(IllegalArgumentException::class.java) { checkpoint.restore(dao, "wrong-profile") }
        queue.init()
        try {
            val prefix = queue.broadcastReceiver!!.skip(1).filter { queue.size() == 325 }.take(1).test()
            instrumentation.runOnMainSync { queue.index = 1 }
            prefix.awaitDone(10, TimeUnit.SECONDS).assertValueCount(1)
            assertEquals(126, queue.index)
            assertEquals("https://example.org/history/126", queue.item!!.url)
            val afterPrepend = requireNotNull(QueueSnapshot.capture(queue, "history", 45_678, 2000))
            assertEquals(126, afterPrepend.displayIndex)
            assertEquals(450, afterPrepend.displaySize)
            val tail = queue.broadcastReceiver!!.skip(1).take(1).test()
            instrumentation.runOnMainSync {
                queue.fetch()
                queue.fetch()
            }
            tail.awaitDone(10, TimeUnit.SECONDS).assertValueCount(1)
            assertTrue(queue.isComplete)
            assertEquals(ids.indices.map { "https://example.org/history/$it" }, queue.streams.map { it.url })
        } finally {
            queue.dispose()
        }
        database.openHelper.writableDatabase.execSQL("DELETE FROM stream_history WHERE stream_id = ?", arrayOf(ids.last()))
        val changed = reader.startQueue(index, 0).blockingGet()
        assertEquals(200, changed.size())
        reader.startQueue(index, 449).test().awaitDone(10, TimeUnit.SECONDS).assertError(IllegalStateException::class.java)
        changed.dispose()
        database.openHelper.writableDatabase.execSQL("DELETE FROM stream_history WHERE stream_id = ?", arrayOf(ids[225]))
        assertThrows(IllegalStateException::class.java) { checkpoint.restore(dao, profile) }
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
        // The streaming projection must be identical to Room's existing mapped result.
        val projected = mutableListOf<org.schabi.newpipe.database.history.model.HistoryIndexRow>()
        dao.visitStatisticsIndexForProfile(profile, Long.MIN_VALUE, Long.MAX_VALUE, projected::add)
        assertEquals(dao.getStatisticsIndexForProfile(profile).blockingGet(), projected)
        val criteria = listOf(
            HistorySelectionCriteria("", "", Long.MIN_VALUE, Long.MAX_VALUE),
            HistorySelectionCriteria("", "éDi", Long.MIN_VALUE, Long.MAX_VALUE),
            HistorySelectionCriteria("", "éDi", start.toLocalDate().toEpochDay(), start.plusDays(1).toLocalDate().toEpochDay()),
            HistorySelectionCriteria("AUDIO,WATCHED", "", start.toLocalDate().toEpochDay(), start.plusDays(1).toLocalDate().toEpochDay()),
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
        // Cross a queue hydration page boundary in a non-default order.
        val selection = criteria.first()
        val expected = HistoryViewOptions.sort(full.filter(selection::matches), "TITLE")
        val index = reader.readIndex(selection, "TITLE").blockingGet()
        val queue = reader.readQueue(index, 201).blockingGet()
        assertEquals(expected.size, queue.size())
        assertEquals(201, queue.index)
        assertEquals(expected.map { it.streamEntity.url }, queue.streams.map { it.url })
        assertEquals(expected[201].streamEntity.url, queue.item!!.url)

        // The window source is independent of the display and reads only requested metadata.
        val windows = reader.queueWindows(index)
        assertEquals(expected.size, windows.size)
        assertEquals(2, windows.pageCount)
        val selectedPage = windows.readAt(201).blockingGet()
        assertEquals(200, selectedPage.offset)
        assertEquals(expected.size - 200, selectedPage.seeds.size)
        assertEquals(expected[201].streamEntity.url, selectedPage.seeds[1].materialize().url)
        // An unrelated removed item must not invalidate the first page or query another profile.
        val lastId = index.idAt(index.size - 1)
        dao.deleteStreamHistoryForProfile(profile, lastId)
        assertEquals(200, windows.readAt(0).blockingGet().seeds.size)
        windows.readAt(index.size - 1).test().awaitDone(10, TimeUnit.SECONDS)
            .assertError(IllegalStateException::class.java)
        assertEquals(1, dao.getQueueWindowForProfile(other, listOf(lastId)).blockingGet().size)
    }

    @Test
    fun queueProjectionPreservesDirectMediaMetadataAndRejectsDeletedProfileMembership() {
        val dao = database.streamHistoryDAO()
        val profile = "queue-projection-profile"
        val other = "queue-projection-other"
        val date = OffsetDateTime.parse("2026-11-01T10:00:00Z")
        val remote = StreamEntity(
            serviceId = 0,
            url = "https://example.org/remote",
            title = "Remote video",
            streamType = StreamType.VIDEO_STREAM,
            duration = 120,
            uploader = "Channel",
            uploaderUrl = "https://example.org/channel",
            thumbnailUrl = "https://example.org/art",
            isShortFormContent = true
        )
        val local = remote.copy(
            serviceId = PlayQueueItem.LOCAL_SERVICE_ID,
            url = "content://media/external/audio/media/42",
            title = "Local song",
            streamType = StreamType.AUDIO_STREAM,
            sourceType = StreamEntity.SOURCE_TYPE_LOCAL,
            mimeType = "audio/mpeg",
            localMediaId = 42L,
            localAlbum = "Album",
            localFolder = "Music"
        )
        val radio = remote.copy(
            serviceId = PlayQueueItem.RADIO_SERVICE_ID,
            url = "https://radio.example/live.m3u8#track",
            title = "Radio track",
            uploader = "Station",
            streamType = StreamType.AUDIO_LIVE_STREAM,
            sourceType = StreamEntity.SOURCE_TYPE_RADIO,
            mimeType = "application/x-mpegURL",
            localAlbum = "News"
        )
        val tv = remote.copy(
            serviceId = PlayQueueItem.LIVE_TV_SERVICE_ID,
            url = "https://tv.example/live.m3u8",
            title = "TV channel",
            streamType = StreamType.LIVE_STREAM,
            sourceType = StreamEntity.SOURCE_TYPE_LIVE_TV,
            mimeType = "application/x-mpegURL"
        )
        val sources = listOf(remote, local, radio, tv)
        val ids = sources.mapIndexed { position, stream ->
            database.streamDAO().insert(stream).also { id ->
                dao.insert(StreamHistoryEntity(id, date.plusDays(position.toLong()), 1, profile))
                dao.insert(StreamHistoryEntity(id, date.plusDays(10), 99, other))
            }
        }
        val reader = HistoryIndexedReader(dao, profile)
        val selection = HistorySelectionCriteria("", "", Long.MIN_VALUE, Long.MAX_VALUE)
        val index = reader.readIndex(selection, "EARLIEST_PLAYED").blockingGet()
        val queue = reader.readQueue(index, 2).blockingGet()
        assertEquals(2, queue.index)
        assertEquals(4, queue.size())
        sources.map { it.toPlayQueueItem() }.zip(queue.streams).forEach { (expected, actual) ->
            assertTrue(expected.isSameItem(actual))
            assertEquals(expected.title, actual.title)
            assertEquals(expected.uploader, actual.uploader)
            assertEquals(expected.uploaderUrl, actual.uploaderUrl)
            assertEquals(expected.duration, actual.duration)
            assertEquals(expected.streamType, actual.streamType)
            assertEquals(expected.mimeType, actual.mimeType)
            assertEquals(expected.localMediaId, actual.localMediaId)
            assertEquals(expected.album, actual.album)
            assertEquals(expected.folder, actual.folder)
            assertEquals(expected.localThumbnailUrl, actual.localThumbnailUrl)
        }
        dao.deleteStreamHistoryForProfile(profile, ids[1])
        assertEquals(setOf(ids[0], ids[2], ids[3]), dao.getQueueWindowForProfile(profile, ids).blockingGet().map { it.streamId }.toSet())
        assertEquals(ids.toSet(), dao.getQueueWindowForProfile(other, ids).blockingGet().map { it.streamId }.toSet())
        reader.readQueue(index, 2).test().awaitDone(10, TimeUnit.SECONDS).assertError(IllegalStateException::class.java)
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

                val mapped = dao.getCompactSelectionIndexForProfile(profile, mode, day, day).blockingGet()
                val visited = mutableListOf<Pair<Long, Long>>()
                dao.visitCompactSelectionIndexForProfile(profile, mode, day, day) { id, millis ->
                    visited.add(id to millis)
                }
                assertEquals(mapped.map { it.streamId to it.latestAccessMillis }, visited)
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

        for ((ascending, mapped) in listOf(true to earliest, false to latest)) {
            val visited = mutableListOf<Pair<Long, Long>>()
            dao.visitChronologicalIndexForProfile(profile, ascending) { id, millis ->
                visited.add(id to millis)
            }
            assertEquals(mapped.map { it.streamId to it.latestAccessMillis }, visited)
        }
        dao.visitChronologicalIndexForProfile("missing-profile", false) { _, _ ->
            error("Missing profile must not yield rows")
        }
        dao.visitCompactSelectionIndexForProfile("missing-profile", "LAST_PLAYED", -1L, 0L) { _, _ ->
            error("Missing profile must not yield rows")
        }

        // A cancelled consumer must release the transaction and leave subsequent reads usable.
        val failure = java.util.concurrent.CancellationException("fixture cancellation")
        val chronologicalFailure = runCatching {
            dao.visitChronologicalIndexForProfile(profile, false) { _, _ -> throw failure }
        }.exceptionOrNull()
        assertEquals(failure, chronologicalFailure)
        assertTrue(!database.inTransaction())

        val compactFailure = runCatching {
            dao.visitCompactSelectionIndexForProfile(profile, "LAST_PLAYED", Long.MIN_VALUE, Long.MAX_VALUE) { _, _ ->
                throw failure
            }
        }.exceptionOrNull()
        assertEquals(failure, compactFailure)
        assertTrue(!database.inTransaction())
        val recovered = mutableListOf<Long>()
        dao.visitChronologicalIndexForProfile(profile, false) { id, _ -> recovered.add(id) }
        assertEquals(latest.map { it.streamId }, recovered)
    }
}
