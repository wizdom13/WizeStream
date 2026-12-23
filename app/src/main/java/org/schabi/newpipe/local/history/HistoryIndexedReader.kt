/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.CancellationException
import org.schabi.newpipe.database.history.dao.StreamHistoryDAO
import org.schabi.newpipe.database.history.model.HistoryChronologicalRow
import org.schabi.newpipe.database.history.model.HistoryIndexRow
import org.schabi.newpipe.database.stream.StreamStatisticsEntry
import org.schabi.newpipe.player.playqueue.HistoryPlayQueue
import org.schabi.newpipe.player.playqueue.LazyQueueItems
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueue

/** Stable ordered IDs and dates only; no StreamEntity, thumbnail, or filter projection is retained. */
internal class HistorySelectionIndex private constructor(
    private val ids: LongArray,
    private val dates: LongArray
) {
    val size: Int get() = ids.size
    fun sameRows(other: HistorySelectionIndex): Boolean = ids.contentEquals(other.ids) && dates.contentEquals(other.dates)

    fun idAt(position: Int): Long = ids[position]
    fun playbackIds(): LongArray = ids.copyOf()
    fun positionOf(streamId: Long): Int = ids.indexOf(streamId)
    fun dateAt(position: Int): LocalDate = Instant.ofEpochMilli(dates[position]).atOffset(ZoneOffset.UTC).toLocalDate()

    fun windowIds(offset: Int, size: Int): List<Long> {
        require(offset in 0..this.size)
        require(size in 1..HistoryPageReader.MAX_PAGE_SIZE)
        val count = size.coerceAtMost(this.size - offset)
        return List(count) { ids[offset + it] }
    }

    companion object {
        /** The chronological projection is already ordered, including equal-time ties. */
        fun chronological(rows: List<HistoryChronologicalRow>): HistorySelectionIndex = HistorySelectionIndex(
            LongArray(rows.size) { rows[it].streamId },
            LongArray(rows.size) { rows[it].latestAccessMillis }
        )

        /** The database supplies latest-played order with stream ID as its stable tie breaker. */
        fun build(
            rows: List<HistoryIndexRow>,
            criteria: HistorySelectionCriteria,
            sortMode: String
        ): HistorySelectionIndex = Accumulator(criteria, sortMode).apply {
            rows.forEach(::accept)
        }.build()
    }

    /** Collect preordered SQL values without intermediate row objects. */
    internal class ChronologicalAccumulator {
        private var ids = LongArray(256)
        private var dates = LongArray(ids.size)
        private var count = 0

        fun accept(id: Long, millis: Long) {
            if (count == ids.size) {
                val capacity = ids.size + ids.size / 2
                ids = ids.copyOf(capacity)
                dates = dates.copyOf(capacity)
            }
            ids[count] = id
            dates[count] = millis
            count++
        }

        fun build(): HistorySelectionIndex = HistorySelectionIndex(ids.copyOf(count), dates.copyOf(count))
    }

    /** Retain only matched IDs, dates and the keys actually needed by the selected sort. */
    internal class Accumulator(
        private val criteria: HistorySelectionCriteria,
        private val sortMode: String
    ) {
        private val sortKeys = if (sortMode in setOf("EARLIEST_PLAYED", "MOST_PLAYED", "LEAST_PLAYED", "TITLE")) {
            ArrayList<SortKey>()
        } else {
            null
        }
        private var ids = LongArray(if (sortKeys == null) 256 else 0)
        private var dates = LongArray(ids.size)
        private var count = 0

        fun accept(row: HistoryIndexRow) {
            if (!criteria.isUnfiltered() && !criteria.matches(row)) return
            val millis = row.latestAccessDate.toInstant().toEpochMilli()
            val keys = sortKeys
            if (keys != null) {
                keys.add(
                    SortKey(
                        row.streamId,
                        millis,
                        if (sortMode == "MOST_PLAYED" || sortMode == "LEAST_PLAYED") row.watchCount else 0,
                        if (sortMode == "TITLE") row.title.lowercase(Locale.ROOT) else null
                    )
                )
                return
            }
            if (count == ids.size) {
                val capacity = ids.size + maxOf(1, ids.size / 2)
                ids = ids.copyOf(capacity)
                dates = dates.copyOf(capacity)
            }
            ids[count] = row.streamId
            dates[count] = millis
            count++
        }

        fun build(checkCancelled: () -> Unit = {}): HistorySelectionIndex {
            checkCancelled()
            val keys = sortKeys
            if (keys == null) {
                return HistorySelectionIndex(ids.copyOf(count), dates.copyOf(count))
            }
            // Stable sorting retains the database stream-ID tie breaker when keys compare equal.
            // Compare primitive keys directly: generic compareBy selectors box Long values
            // on each comparison during large filtered History sorts.
            val comparator = when (sortMode) {
                "EARLIEST_PLAYED" -> Comparator<SortKey> { left, right ->
                    val byDate = left.millis.compareTo(right.millis)
                    if (byDate != 0) byDate else left.id.compareTo(right.id)
                }

                "MOST_PLAYED" -> Comparator<SortKey> { left, right ->
                    val byCount = right.watchCount.compareTo(left.watchCount)
                    if (byCount != 0) byCount else right.millis.compareTo(left.millis)
                }

                "LEAST_PLAYED" -> Comparator<SortKey> { left, right ->
                    val byCount = left.watchCount.compareTo(right.watchCount)
                    if (byCount != 0) byCount else right.millis.compareTo(left.millis)
                }

                else -> Comparator<SortKey> { left, right ->
                    val byTitle = compareValues(left.title, right.title)
                    if (byTitle != 0) byTitle else right.millis.compareTo(left.millis)
                }
            }
            keys.sortWith { left, right ->
                checkCancelled()
                comparator.compare(left, right)
            }
            checkCancelled()
            return HistorySelectionIndex(
                LongArray(keys.size) { keys[it].id },
                LongArray(keys.size) { keys[it].millis }
            )
        }

        private data class SortKey(val id: Long, val millis: Long, val watchCount: Long, val title: String?)
    }
}

/**
 * Stop the cursor visitor when a superseded History request is disposed.
 * Throwing from the visitor unwinds the DAO's cursor.use and read transaction.
 */
internal fun readCancellableHistoryIndex(
    criteria: HistorySelectionCriteria,
    sortMode: String,
    visit: ((HistoryIndexRow) -> Unit) -> Unit
): Single<HistorySelectionIndex> = Single.create { emitter ->
    if (emitter.isDisposed) return@create
    try {
        val selection = HistorySelectionIndex.Accumulator(criteria, sortMode)
        val checkCancelled = {
            if (emitter.isDisposed) throw CancellationException("History selection disposed")
        }
        visit { row ->
            checkCancelled()
            selection.accept(row)
        }
        if (!emitter.isDisposed) {
            val index = selection.build(checkCancelled)
            if (!emitter.isDisposed) emitter.onSuccess(index)
        }
    } catch (error: Exception) {
        // Disposal races must not publish an obsolete result or an undeliverable error.
        emitter.tryOnError(error)
    }
}

/** Traverse a SQL-ordered projection without constructing a list of row objects. */
internal fun readCancellableChronologicalIndex(
    visit: ((Long, Long) -> Unit) -> Unit
): Single<HistorySelectionIndex> = Single.create { emitter ->
    if (emitter.isDisposed) return@create
    try {
        val selection = HistorySelectionIndex.ChronologicalAccumulator()
        visit { id, millis ->
            if (emitter.isDisposed) throw CancellationException("History selection disposed")
            selection.accept(id, millis)
        }
        if (!emitter.isDisposed) {
            val index = selection.build()
            if (!emitter.isDisposed) emitter.onSuccess(index)
        }
    } catch (error: Exception) {
        emitter.tryOnError(error)
    }
}

/** Each read is transactional, but the index and windows are not a shared database snapshot. */
internal class HistoryIndexedReader(
    private val dao: StreamHistoryDAO,
    private val profileId: String
) {
    init {
        require(profileId.isNotBlank())
    }

    fun readIndex(criteria: HistorySelectionCriteria, sortMode: String): Single<HistorySelectionIndex> {
        val index = if (criteria.isUnfiltered() &&
            (sortMode == "LAST_PLAYED" || sortMode == "EARLIEST_PLAYED")
        ) {
            readCancellableChronologicalIndex { accept ->
                dao.visitChronologicalIndexForProfile(profileId, sortMode == "EARLIEST_PLAYED", accept)
            }
        } else if (criteria.isDateOnly() && sortMode != "TITLE") {
            readCancellableChronologicalIndex { accept ->
                dao.visitCompactSelectionIndexForProfile(
                    profileId,
                    sortMode,
                    criteria.dateFrom,
                    criteria.dateTo,
                    accept
                )
            }
        } else {
            readCancellableHistoryIndex(criteria, sortMode) { accept ->
                dao.visitStatisticsIndexForProfile(profileId, criteria.dateFrom, criteria.dateTo, accept)
            }
        }
        return index.subscribeOn(Schedulers.io())
    }

    fun readWindow(index: HistorySelectionIndex, offset: Int, size: Int): Single<List<StreamStatisticsEntry>> {
        val ids = index.windowIds(offset, size)
        if (ids.isEmpty()) return Single.just(emptyList())
        return dao.getStatisticsWindowForProfile(profileId, ids)
            .map { rows ->
                val byId = rows.associateBy { it.streamId }
                check(byId.size == ids.size) { "History selection changed; reload the index" }
                ids.map { id -> checkNotNull(byId[id]) { "History selection changed; reload the index" } }
            }
            .subscribeOn(Schedulers.io())
    }

    fun queueWindows(index: HistorySelectionIndex): HistoryQueueWindows = HistoryQueueWindows(dao, profileId, index)

    fun startQueue(index: HistorySelectionIndex, start: Int): Single<PlayQueue> {
        require(start in 0 until index.size)
        if (index.size <= HistoryQueueWindows.PAGE_SIZE) return readQueue(index, start)
        return Single.fromCallable { index.playbackIds() }
            .subscribeOn(Schedulers.io())
            .flatMap { ids -> HistoryPlayQueue.start(dao, profileId, ids, start) }
    }

    /** Snapshot ordered playback metadata on IO; materialize item objects only on demand. */
    fun readQueue(index: HistorySelectionIndex, start: Int): Single<PlayQueue> {
        require(start in 0 until index.size)
        val windows = queueWindows(index)
        return Flowable.range(0, windows.pageCount)
            .concatMapSingle { page ->
                windows.readPage(page).map { it.seeds }
            }
            .collect({ LazyQueueItems.SeedBuilder(index.size) }, { queue, page -> queue.addPage(page) })
            .map<PlayQueue> { LocalMediaPlayQueue(it.build(), start) }
            .subscribeOn(Schedulers.io())
    }

    fun changes() = dao.observeStatisticsPageChanges(profileId).subscribeOn(Schedulers.io())
}
