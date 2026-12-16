/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.content.Context
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.playqueue.LazyQueueItems
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.QueueItemSeed
import org.schabi.newpipe.util.PluginObjectInputStream
import org.schabi.newpipe.util.StateCacheFile

/** Opt-in 67k workloads for filtered projection, bounded row hydration and disk-state restoration. */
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

    @Test(timeout = 240_000)
    fun largeQueueDiskStatePreservesShuffleAndRecoveryWithoutHydratingSource() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Run in the dedicated large-library CI job", args.getString("historyMemoryStress") == "true")
        val context = ApplicationProvider.getApplicationContext<Context>()
        val target = File(context.cacheDir, "history-disk-state-${UUID.randomUUID()}.cache")
        try {
            val builder = LazyQueueItems.SeedBuilder(COUNT)
            for (offset in 0 until COUNT step HistoryQueueWindows.PAGE_SIZE) {
                builder.addPage(
                    List(minOf(HistoryQueueWindows.PAGE_SIZE, COUNT - offset)) { position ->
                        val id = offset + position
                        QueueItemSeed.from(
                            StreamEntity(
                                serviceId = 0,
                                url = "https://example.invalid/history/$id",
                                title = "Stream $id",
                                streamType = StreamType.VIDEO_STREAM,
                                duration = 600,
                                uploader = "Fixture"
                            )
                        )
                    }
                )
            }
            val items = builder.build()
            val queue = LocalMediaPlayQueue(items, COUNT / 2)
            queue.setRecovery(COUNT / 2, 1234L)
            queue.shuffle()
            val view = queue.streams
            assertEquals(1, items.materializedCount())

            val runtime = Runtime.getRuntime()
            val beforeWrite = runtime.totalMemory() - runtime.freeMemory()
            val writeStart = SystemClock.elapsedRealtime()
            StateCacheFile.write(target, arrayListOf(queue, view))
            val writeMillis = SystemClock.elapsedRealtime() - writeStart
            val afterWrite = runtime.totalMemory() - runtime.freeMemory()
            assertTrue(target.length() > 0)
            assertEquals(1, items.materializedCount())

            val readStart = SystemClock.elapsedRealtime()
            val restored = PluginObjectInputStream(target.inputStream()).use {
                it.readObject() as List<*>
            }
            val readMillis = SystemClock.elapsedRealtime() - readStart
            val afterRead = runtime.totalMemory() - runtime.freeMemory()
            val restoredQueue = restored[0] as LocalMediaPlayQueue
            val restoredView = restored[1] as List<*>
            assertEquals(COUNT, restoredQueue.size())
            assertSame(restoredQueue.item, restoredView[0])
            assertEquals(1234L, restoredQueue.item?.recoveryPosition)
            val selected = requireNotNull(restoredQueue.item)
            val another = requireNotNull(restoredQueue.getItem(1))
            assertSame(another, restoredView[1])
            restoredQueue.unshuffle()
            assertEquals(COUNT / 2, restoredQueue.index)
            assertSame(selected, restoredQueue.item)
            assertSame(another, restoredQueue.getItem(restoredQueue.indexOf(another)))
            assertEquals("https://example.invalid/history/0", restoredQueue.getItem(0)?.url)
            assertEquals("https://example.invalid/history/${COUNT - 1}", restoredQueue.getItem(COUNT - 1)?.url)
            assertEquals(1, items.materializedCount())
            Log.i(
                "HistoryDiskStateStress",
                "rows=$COUNT bytes=${target.length()} writeMs=$writeMillis readMs=$readMillis " +
                    "sampledHeapBefore=$beforeWrite sampledHeapAfterWrite=$afterWrite sampledHeapAfterRead=$afterRead"
            )
        } finally {
            target.delete()
        }
    }

    @Test(timeout = 240_000)
    fun playbackStartupReadsOnlyTheSelectedRange() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Run in the dedicated large-library CI job", args.getString("historyMemoryStress") == "true")
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "history-startup-${UUID.randomUUID()}.db"
        val database = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
        try {
            seed(database, 100_000)
            val reader = HistoryIndexedReader(database.streamHistoryDAO(), PROFILE)
            val all = HistorySelectionCriteria("", "", Long.MIN_VALUE, Long.MAX_VALUE)
            val before = SystemClock.elapsedRealtime()
            val index = reader.readIndex(all, "LAST_PLAYED").blockingGet()
            assertEquals(100_000, index.size)
            val indexMs = SystemClock.elapsedRealtime() - before
            val runtime = Runtime.getRuntime()
            for (count in listOf(COUNT, index.size)) {
                val selection = HistorySelectionIndex.ChronologicalAccumulator().apply {
                    repeat(count) { accept(index.idAt(it), 0L) }
                }.build()
                for (start in listOf(0, count / 2, count - 1, 199, 200)) {
                    val heap = runtime.totalMemory() - runtime.freeMemory()
                    val gc = Debug.getRuntimeStat("art.gc.gc-count")?.toLongOrNull()
                    val begin = SystemClock.elapsedRealtimeNanos()
                    val queue = reader.startQueue(selection, start).blockingGet()
                    val micros = (SystemClock.elapsedRealtimeNanos() - begin) / 1000
                    val delta = runtime.totalMemory() - runtime.freeMemory() - heap
                    val collections = gc?.let { Debug.getRuntimeStat("art.gc.gc-count")?.toLongOrNull()?.minus(it) }
                    assertEquals(HistoryQueueWindows.PAGE_SIZE, queue.size())
                    assertEquals("https://example.invalid/history/${selection.idAt(start)}", queue.item!!.url)
                    assertEquals(start >= count - HistoryQueueWindows.PAGE_SIZE / 2, queue.isComplete)
                    Log.i(
                        "HistoryDiskStateStress",
                        "startup rows=$count selected=$start loaded=${queue.size()} index100kMs=$indexMs " +
                            "startupUs=$micros heapDelta=$delta gc=$collections pssKiB=${Debug.getPss()}"
                    )
                    queue.dispose()
                }
            }
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    private fun seed(database: AppDatabase, count: Int = COUNT) {
        val sqlite = database.openHelper.writableDatabase
        sqlite.compileStatement(
            "INSERT INTO streams (uid, service_id, url, title, stream_type, duration, uploader) VALUES (?, 0, ?, ?, 'VIDEO_STREAM', 600, 'Fixture')"
        ).use { stream ->
            sqlite.compileStatement(
                "INSERT INTO stream_history (stream_id, access_date, repeat_count, profile_id) VALUES (?, ?, 1, ?)"
            ).use { history ->
                database.runInTransaction {
                    for (id in 1..count + 1) {
                        val title = if (id % 2 == 0 || id > count) "Épisode" else "Music"
                        stream.bindLong(1, id.toLong())
                        stream.bindString(2, "https://example.invalid/history/$id")
                        stream.bindString(3, "$title ${id.toString().padStart(6, '0')}")
                        stream.executeInsert()
                        history.bindLong(1, id.toLong())
                        history.bindLong(2, 1_750_000_000_000L - id * 1000L)
                        history.bindString(3, if (id <= count) PROFILE else OTHER_PROFILE)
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
