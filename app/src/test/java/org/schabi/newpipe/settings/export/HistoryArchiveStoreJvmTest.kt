/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import android.app.Application
import androidx.room.Room
import java.time.OffsetDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HistoryArchiveStoreJvmTest {
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun exportingAndMergingManuallyMarkedItemsPreservesZeroViewsAndProfileIsolation() {
        val remoteId = database.streamDAO().insert(
            StreamEntity(
                serviceId = 0,
                url = "https://example.com/marked",
                title = "Marked video",
                streamType = StreamType.VIDEO_STREAM,
                duration = 120,
                uploader = "Creator"
            )
        )
        val localId = database.streamDAO().insert(
            StreamEntity(
                serviceId = -1,
                url = "content://media/external/audio/media/42",
                title = "Marked local track",
                streamType = StreamType.AUDIO_STREAM,
                duration = 180,
                uploader = "Artist",
                sourceType = "LOCAL"
            )
        )
        val date = OffsetDateTime.parse("2026-11-30T10:00:00Z")
        // These are the valid zero-view rows created by Mark as watched before any playback.
        database.streamHistoryDAO().insert(StreamHistoryEntity(remoteId, date, 0, "source"))
        database.streamHistoryDAO().insert(StreamHistoryEntity(localId, date.plusSeconds(1), 0, "source"))
        database.streamHistoryDAO().insert(StreamHistoryEntity(remoteId, date, 7, "unrelated"))

        val source = HistoryArchiveStore(database, "source")
        val exported = source.export()
        assertEquals(listOf(0L, 0L), exported.watches.map { it.repeatCount })
        assertEquals(listOf(0, -1), exported.watches.map { it.serviceId })
        val decoded = HistoryArchiveCodec.decode(HistoryArchiveCodec.encode(exported).byteInputStream())
        val recordedCounts = mutableListOf<Long>()
        val destination = HistoryArchiveStore(database, "destination", recordWatch = { _, _, count -> recordedCounts.add(count) })

        assertEquals(2, destination.merge(decoded))
        assertEquals(exported, destination.export())
        assertEquals(listOf(0L, 0L), recordedCounts)
        assertEquals(0, destination.merge(decoded))
        assertEquals(listOf(0L, 0L), recordedCounts)
        assertEquals(exported, source.export())
        assertEquals(listOf(7L), HistoryArchiveStore(database, "unrelated").export().watches.map { it.repeatCount })
    }
}
