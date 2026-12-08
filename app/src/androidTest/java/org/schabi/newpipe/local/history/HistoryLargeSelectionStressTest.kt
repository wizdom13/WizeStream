/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.database.AppDatabase

/** The opt-in 67k workload exercises the full filtered projection and bounded row hydration. */
@RunWith(AndroidJUnit4::class)
class HistoryLargeSelectionStressTest {
    @Test(timeout = 240_000)
    fun largeUnicodeSelectionRetainsOrderAndProfileBoundary() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Run in the dedicated large-library CI job", args.getString("historyMemoryStress") == "true")
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "history-large-selection-${UUID.randomUUID()}.db"
        val database = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
        try {
            seed(database)
            val reader = HistoryIndexedReader(database.streamHistoryDAO(), PROFILE)
            val criteria = HistorySelectionCriteria("", "ÉPISODE", Long.MIN_VALUE, Long.MAX_VALUE)
            val index = reader.readIndex(criteria, "TITLE").blockingGet()
            assertEquals(COUNT / 2, index.size)
            // Even-numbered IDs have zero-padded matching titles; title order is ascending.
            for (offset in listOf(0, 99, 200, index.size / 2, index.size - 101, index.size - 1)) {
                val rows = reader.readWindow(index, offset, HistoryPagedDisplay.PAGE_SIZE).blockingGet()
                val expectedCount = minOf(HistoryPagedDisplay.PAGE_SIZE, index.size - offset)
                assertEquals(expectedCount, rows.size)
                assertTrue(rows.size <= HistoryPagedDisplay.PAGE_SIZE)
                rows.forEachIndexed { position, row ->
                    val expectedId = (offset + position + 1) * 2L
                    assertEquals(expectedId, row.streamId)
                    assertEquals(expectedId, index.idAt(offset + position))
                    assertEquals(0L, row.progressMillis)
                }
            }
            val other = HistoryIndexedReader(database.streamHistoryDAO(), OTHER_PROFILE)
            val otherIndex = other.readIndex(criteria, "TITLE").blockingGet()
            assertEquals(1, otherIndex.size)
            assertEquals(COUNT + 1L, otherIndex.idAt(0))
            // Rebuild for a different filter after the large sorted selection.
            val absent = HistorySelectionCriteria("", "absent-title", Long.MIN_VALUE, Long.MAX_VALUE)
            assertEquals(0, reader.readIndex(absent, "LAST_PLAYED").blockingGet().size)
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    private fun seed(database: AppDatabase) {
        val sqlite = database.openHelper.writableDatabase
        sqlite.compileStatement(
            "INSERT INTO streams (uid, service_id, url, title, stream_type, duration, uploader) VALUES (?, 0, ?, ?, 'VIDEO_STREAM', 600, 'Fixture')"
        ).use { stream ->
            sqlite.compileStatement(
                "INSERT INTO stream_history (stream_id, access_date, repeat_count, profile_id) VALUES (?, ?, 1, ?)"
            ).use { history ->
                database.runInTransaction {
                    for (id in 1..COUNT + 1) {
                        val title = if (id % 2 == 0 || id > COUNT) "Épisode" else "Music"
                        stream.bindLong(1, id.toLong())
                        stream.bindString(2, "https://example.invalid/history/$id")
                        stream.bindString(3, "$title ${id.toString().padStart(6, '0')}")
                        stream.executeInsert()
                        history.bindLong(1, id.toLong())
                        history.bindLong(2, 1_750_000_000_000L - id * 1000L)
                        history.bindString(3, if (id <= COUNT) PROFILE else OTHER_PROFILE)
                        history.executeInsert()
                    }
                }
            }
        }
    }

    private companion object {
        const val COUNT = 67_000
        const val PROFILE = "large-selection"
        const val OTHER_PROFILE = "other-large-selection"
    }
}
