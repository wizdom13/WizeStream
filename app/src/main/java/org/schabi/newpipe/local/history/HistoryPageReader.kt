/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.database.history.dao.StreamHistoryDAO
import org.schabi.newpipe.database.stream.StreamStatisticsEntry

/** Keyset cursor for the latest-played order. SQLite stores dates as UTC epoch milliseconds. */
internal data class HistoryPageCursor(val latestAccessMillis: Long, val streamId: Long)

internal data class HistoryPage(
    val entries: List<StreamStatisticsEntry>,
    val next: HistoryPageCursor?
)

/**
 * A stateless, profile-bound paging reader. It does not accumulate pages or retain a full list.
 * Consumers must discard cursors/windows on changes(), including updates to watch progress.
 * A single page is transactional; a sequence of pages is not a frozen database snapshot.
 */
internal class HistoryPageReader(
    private val dao: StreamHistoryDAO,
    private val profileId: String
) {
    init {
        require(profileId.isNotBlank())
    }

    fun read(after: HistoryPageCursor? = null, size: Int = DEFAULT_PAGE_SIZE): Single<HistoryPage> {
        require(size in 1..MAX_PAGE_SIZE)
        return dao.getStatisticsPageForProfile(
            profileId,
            after != null,
            after?.latestAccessMillis ?: 0L,
            after?.streamId ?: 0L,
            size + 1
        ).map { rows ->
            val entries = rows.take(size)
            val next = if (rows.size > size) {
                val last = entries.last()
                HistoryPageCursor(last.latestAccessDate.toInstant().toEpochMilli(), last.streamId)
            } else {
                null
            }
            HistoryPage(entries, next)
        }.subscribeOn(Schedulers.io())
    }

    fun count(): Single<Long> = dao.countStatisticsForProfile(profileId).subscribeOn(Schedulers.io())

    /** Includes an initial signal. Never suppress repeated Boolean values. */
    fun changes(): Flowable<Boolean> = dao.observeStatisticsPageChanges(profileId).subscribeOn(Schedulers.io())

    companion object {
        const val DEFAULT_PAGE_SIZE = 100
        const val MAX_PAGE_SIZE = 200
    }
}
