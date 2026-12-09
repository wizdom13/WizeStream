/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.OffsetDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.testUtil.TestDatabase

@RunWith(AndroidJUnit4::class)
class LocalMediaAffinityDaoTest {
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
    fun queryAggregatesOnlyLocalVisitsForCapturedProfileAndCapsRows() {
        val history = database.streamHistoryDAO()
        val now = OffsetDateTime.parse("2026-12-01T00:00:00Z")
        for (number in 1..205) {
            val id = database.streamDAO().insert(
                StreamEntity(
                    serviceId = -1,
                    url = "content://local/$number",
                    title = "Track $number",
                    streamType = StreamType.AUDIO_STREAM,
                    duration = 120,
                    uploader = "Artist",
                    sourceType = StreamEntity.SOURCE_TYPE_LOCAL,
                    localAlbum = "Album"
                )
            )
            history.insert(StreamHistoryEntity(id, now.plusSeconds(number.toLong()), 2, "local-profile"))
            history.insert(StreamHistoryEntity(id, now.plusDays(1), 99, "other-profile"))
            if (number == 205) history.insert(StreamHistoryEntity(id, now, 3, "local-profile"))
        }
        val remoteId = database.streamDAO().insert(
            StreamEntity(serviceId = 0, url = "https://example.org/remote", title = "Remote", streamType = StreamType.VIDEO_STREAM, duration = 120, uploader = "Remote")
        )
        history.insert(StreamHistoryEntity(remoteId, now.plusDays(2), 100, "local-profile"))
        val rows = history.getRecentLocalMediaAffinity("local-profile")
        assertEquals(200, rows.size)
        assertEquals("content://local/205", rows.first().url)
        assertEquals(5L, rows.first().watchCount)
        assertEquals("Album", rows.first().album)
        assertEquals("content://local/6", rows.last().url)
        assertEquals(99L, history.getRecentLocalMediaAffinity("other-profile").first().watchCount)
        assertEquals(0, history.getRecentLocalMediaAffinity("missing-profile").size)
    }
}
