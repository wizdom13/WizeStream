/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import org.schabi.newpipe.database.history.dao.StreamHistoryDAO
import org.schabi.newpipe.database.history.model.HistoryChronologicalRow
import org.schabi.newpipe.database.history.model.HistoryIndexRow
import org.schabi.newpipe.database.stream.StreamStatisticsEntry
import org.schabi.newpipe.player.playqueue.LazyQueueItems
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.QueueItemSeed

/** Stable ordered IDs and dates only; no StreamEntity, thumbnail, or filter projection is retained. */
internal class HistorySelectionIndex private constructor(
    private val ids: LongArray,
    private val dates: LongArray
) {
    val size: Int get() = ids.size
    fun idAt(position: Int): Long = ids[position]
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
        ): HistorySelectionIndex {
            // The database already supplies latest-played ordering. For unsorted selections,
            // build primitive arrays directly instead of retaining a second list of row references.
            if (sortMode == "LAST_PLAYED") {
                if (criteria.isUnfiltered()) return compact(rows)
                var ids = LongArray(minOf(rows.size, 256))
                var dates = LongArray(ids.size)
                var count = 0
                for (row in rows) {
                    if (!criteria.matches(row)) continue
                    if (count == ids.size) {
                        val capacity = ids.size + minOf(ids.size, rows.size - ids.size)
                        ids = ids.copyOf(capacity)
                        dates = dates.copyOf(capacity)
                    }
                    ids[count] = row.streamId
                    dates[count] = row.latestAccessDate.toInstant().toEpochMilli()
                    count++
                }
                return if (count == ids.size) {
                    HistorySelectionIndex(ids, dates)
                } else {
                    HistorySelectionIndex(ids.copyOf(count), dates.copyOf(count))
                }
            }
            val selected = if (criteria.isUnfiltered()) rows else rows.filter(criteria::matches)
            val ordered = when (sortMode) {
                "EARLIEST_PLAYED" -> selected.sortedWith(compareBy<HistoryIndexRow> { it.latestAccessDate }.thenBy { it.streamId })

                "MOST_PLAYED" -> selected.sortedWith(compareByDescending<HistoryIndexRow> { it.watchCount }.thenByDescending { it.latestAccessDate })

                "LEAST_PLAYED" -> selected.sortedWith(compareBy<HistoryIndexRow> { it.watchCount }.thenByDescending { it.latestAccessDate })

                "TITLE" -> selected.map { TitleSortRow(it, it.title.lowercase(Locale.ROOT)) }
                    .sortedWith(compareBy<TitleSortRow> { it.key }.thenByDescending { it.row.latestAccessDate })
                    .map { it.row }

                else -> selected
            }
            return compact(ordered)
        }

        private data class TitleSortRow(val row: HistoryIndexRow, val key: String)

        private fun compact(rows: List<HistoryIndexRow>) = HistorySelectionIndex(
            LongArray(rows.size) { rows[it].streamId },
            LongArray(rows.size) { rows[it].latestAccessDate.toInstant().toEpochMilli() }
        )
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
            dao.getChronologicalIndexForProfile(profileId, sortMode == "EARLIEST_PLAYED")
                .map { HistorySelectionIndex.chronological(it) }
        } else if (criteria.isDateOnly() && sortMode != "TITLE") {
            dao.getCompactSelectionIndexForProfile(profileId, sortMode, criteria.dateFrom, criteria.dateTo)
                .map { HistorySelectionIndex.chronological(it) }
        } else {
            dao.getStatisticsIndexForProfile(profileId, criteria.dateFrom, criteria.dateTo)
                .map { HistorySelectionIndex.build(it, criteria, sortMode) }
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

    /** Snapshot ordered playback metadata on IO; materialize item objects only on demand. */
    fun readQueue(index: HistorySelectionIndex, start: Int): Single<PlayQueue> {
        require(start in 0 until index.size)
        val pageSize = HistoryPageReader.MAX_PAGE_SIZE
        val pageCount = (index.size - 1) / pageSize + 1
        return Flowable.range(0, pageCount)
            .concatMapSingle { page ->
                val ids = index.windowIds(page * pageSize, pageSize)
                dao.getQueueWindowForProfile(profileId, ids).map { rows ->
                    val byId = rows.associateBy { it.streamId }
                    check(byId.size == ids.size) { "History selection changed; reload the index" }
                    ids.map { id ->
                        QueueItemSeed.from(checkNotNull(byId[id]) { "History selection changed; reload the index" })
                    }
                }
            }
            .collect({ LazyQueueItems.SeedBuilder(index.size) }, { queue, page -> queue.addPage(page) })
            .map<PlayQueue> { LocalMediaPlayQueue(it.build(), start) }
            .subscribeOn(Schedulers.io())
    }

    fun changes() = dao.observeStatisticsPageChanges(profileId).subscribeOn(Schedulers.io())
}
