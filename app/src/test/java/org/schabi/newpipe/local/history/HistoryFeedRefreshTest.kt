/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.app.Application
import androidx.room.Room
import io.reactivex.rxjava3.android.plugins.RxAndroidPlugins
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.TestScheduler
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

/** Drive real Room invalidations while independently controlling reads, UI delivery and throttling. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HistoryFeedRefreshTest {
    private val io = TestScheduler()
    private val ui = TestScheduler()
    private val clock = TestScheduler()
    private val criteria = HistorySelectionCriteria("", "", Long.MIN_VALUE, Long.MAX_VALUE)
    private val profile = "viewer"
    private val date = OffsetDateTime.parse("2026-11-01T00:00:00Z")
    private lateinit var db: AppDatabase
    private lateinit var display: HistoryPagedDisplay
    private val errors = mutableListOf<Throwable>()
    private val ready = mutableListOf<List<Long?>>()
    private val windows = mutableListOf<Int>()
    private val played = mutableListOf<String>()

    @Before
    fun setup() {
        RxJavaPlugins.setIoSchedulerHandler { io }
        RxJavaPlugins.setComputationSchedulerHandler { clock }
        RxAndroidPlugins.setMainThreadSchedulerHandler { ui }
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        display = HistoryPagedDisplay(
            HistoryIndexedReader(db.streamHistoryDAO(), profile),
            {},
            { ready.add(listOf(display.itemAt(0)?.streamId, display.itemAt(100)?.streamId)) },
            { offset, _ -> windows.add(offset) },
            { errors.add(it) }
        )
    }

    @After
    fun cleanup() {
        if (::display.isInitialized) display.close()
        if (::db.isInitialized) db.close()
        RxAndroidPlugins.reset()
        RxJavaPlugins.reset()
    }

    private fun stream(n: Int) = StreamEntity(
        serviceId = 0,
        url = "https://example.org/video/$n",
        title = "Video $n",
        streamType = StreamType.VIDEO_STREAM,
        duration = 120,
        uploader = "Channel"
    ).also { it.uid = db.streamDAO().insert(it) }

    private fun drain() {
        io.triggerActions()
        ui.triggerActions()
        assertTrue(errors.toString(), errors.isEmpty())
    }

    private fun openHistory(): List<StreamEntity> {
        val rows = (0..101).map { n ->
            stream(n).also { db.streamHistoryDAO().insert(StreamHistoryEntity(it.uid, date.minusSeconds(n.toLong()), 1, profile)) }
        }
        display.select(criteria, "LAST_PLAYED")
        drain()
        assertEquals(102, display.itemCount)
        display.requestItem(0)
        drain()
        display.requestItem(100)
        drain()
        assertEquals(listOf(0, 100), windows)
        return rows
    }

    private fun click(position: Int) {
        display.requestQueue(position, false, { played.add(requireNotNull(it.item).url) }, { errors.add(it) })
    }

    @Test
    fun feedWritesKeepBothPagesVisibleUntilUpdatedMetadataArrives() {
        val rows = openHistory()
        val expected = listOf(rows.first().uid, rows[100].uid)
        // Feed entries share the streams table but have no history visits.
        repeat(12) { stream(500 + it) }
        db.streamDAO().update(rows[100].copy(title = "Fresh title"))
        clock.advanceTimeBy(499, TimeUnit.MILLISECONDS)
        drain()
        assertEquals(1, ready.size)
        clock.advanceTimeBy(1, TimeUnit.MILLISECONDS)
        drain()
        // Metadata-only updates keep both pages visible without resetting the adapter.
        assertEquals(1, ready.size)
        assertEquals(expected, listOf(display.itemAt(0)?.streamId, display.itemAt(100)?.streamId))
        assertEquals("Video 100", display.itemAt(100)?.streamEntity?.title)
        drain()
        drain()
        assertEquals("Fresh title", display.itemAt(100)?.streamEntity?.title)
        assertEquals(102, display.residentItemCount)
        assertEquals(listOf(0, 100, 100), windows)
    }

    @Test
    fun scrollingAndPlaybackSurviveRefreshButChangedMembershipDropsStaleRows() {
        val rows = openHistory()
        val last = rows.last()
        db.streamHistoryDAO().insert(StreamHistoryEntity(last.uid, date.plusSeconds(1), 1, profile))
        clock.advanceTimeBy(500, TimeUnit.MILLISECONDS)
        io.triggerActions()
        // A click on the still-visible page belongs to the old ordering.
        click(101)
        ui.triggerActions()
        assertEquals(last.uid, display.idAt(0))
        assertEquals(listOf(null, null), ready.last())
        display.requestItem(100)
        display.requestItem(0)
        drain()
        drain()
        assertEquals(listOf(last.url), played)
        assertEquals(last.uid, display.itemAt(0)?.streamId)
        assertEquals(rows[99].uid, display.itemAt(100)?.streamId)
    }

    @Test
    fun changingSelectionAndClosingDiscardQueuedPlaybackAndWindowCallbacks() {
        openHistory()
        click(1)
        io.triggerActions()
        display.select(criteria, "EARLIEST_PLAYED")
        drain()
        assertNull(display.itemAt(0))
        display.requestItem(0)
        click(0)
        io.triggerActions()
        display.close()
        drain()
        assertEquals(listOf(0, 100), windows)
        assertTrue(played.isEmpty())
        assertEquals(0, display.residentItemCount)
    }
}
