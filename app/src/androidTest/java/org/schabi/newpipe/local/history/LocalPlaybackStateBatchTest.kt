/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import androidx.test.core.app.ApplicationProvider
import java.time.OffsetDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.LocalItem
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.database.playlist.model.PlaylistStreamEntity
import org.schabi.newpipe.database.stream.StreamStatisticsEntry
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.testUtil.TestDatabase
import org.schabi.newpipe.testUtil.TrampolineSchedulerRule

class LocalPlaybackStateBatchTest {
    private lateinit var database: AppDatabase

    @get:Rule
    val trampolineScheduler = TrampolineSchedulerRule()

    @Before
    fun setup() {
        database = TestDatabase.createReplacingNewPipeDatabase()
    }

    @After
    fun cleanup() {
        TestDatabase.closeReplacingNewPipeDatabase(database)
    }

    @Test
    fun preservesOrderedDuplicatesMissingStatesAndProfilesAcrossWindows() {
        val profile = "batch-profile"
        val other = "batch-other"
        val stream = fixture("first")
        val first = database.streamDAO().insert(stream)
        val second = database.streamDAO().insert(fixture("second"))
        val expected = StreamStateEntity(first, 12_000, profile)
        database.streamStateDAO().insertAll(
            listOf(expected, StreamStateEntity(first, 42_000, other), StreamStateEntity(second, 33_000, other))
        )

        val unsupported = object : LocalItem {
            override val localItemType = LocalItem.LocalItemType.PLAYLIST_LOCAL_ITEM
        }
        val rows = listOf(
            PlaylistStreamEntry(stream, 0, first, 0),
            PlaylistStreamEntity(1, second, 1),
            StreamStatisticsEntry(stream, 0, first, OffsetDateTime.now(), 1),
            unsupported
        ) + List(1_001) { PlaylistStreamEntity(1, 10_000L + it, it) } +
            PlaylistStreamEntity(1, first, 1_005)

        val manager = HistoryRecordManager(ApplicationProvider.getApplicationContext(), profile)
        val result = manager.loadLocalStreamStateBatch(rows).blockingGet()
        assertEquals(listOf(expected, null, expected, null) + List(1_001) { null } + expected, result)
        assertEquals(emptyList<StreamStateEntity>(), manager.loadLocalStreamStateBatch(emptyList()).blockingGet())
        assertEquals(listOf(null), manager.loadLocalStreamStateBatch(listOf(unsupported)).blockingGet())
    }

    private fun fixture(name: String) = StreamEntity(
        serviceId = 0,
        url = "https://example.org/$name",
        title = name,
        streamType = StreamType.VIDEO_STREAM,
        duration = 60,
        uploader = "Channel"
    )
}
