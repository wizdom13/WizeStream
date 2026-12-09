/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.database.history.dao.StreamHistoryDAO
import org.schabi.newpipe.player.playqueue.QueueItemSeed

/**
 * Playback metadata pages for one immutable, profile-bound ordered selection.
 * No UI owner, retained page cache, or implicit full-queue traversal.
 * Each subscription reads only the requested page and fails if its membership changed.
 */
internal class HistoryQueueWindows(
    private val dao: StreamHistoryDAO,
    private val profileId: String,
    private val selection: HistorySelectionIndex
) {
    init {
        require(profileId.isNotBlank())
    }

    val size: Int get() = selection.size
    val pageCount: Int get() = if (size == 0) 0 else (size - 1) / PAGE_SIZE + 1

    fun readAt(position: Int): Single<Page> {
        require(position in 0 until size)
        return readPage(position / PAGE_SIZE)
    }

    fun readPage(page: Int): Single<Page> {
        require(page in 0 until pageCount)
        val offset = page * PAGE_SIZE
        return Single.defer {
            val ids = selection.windowIds(offset, PAGE_SIZE)
            dao.getQueueWindowForProfile(profileId, ids).map { rows ->
                val byId = rows.associateBy { it.streamId }
                check(byId.size == ids.size) { "History selection changed; reload the index" }
                val seeds = ids.map { id ->
                    QueueItemSeed.from(checkNotNull(byId[id]) { "History selection changed; reload the index" })
                }
                Page(offset, seeds)
            }
        }.subscribeOn(Schedulers.io())
    }

    internal data class Page(val offset: Int, val seeds: List<QueueItemSeed>)

    companion object {
        const val PAGE_SIZE = HistoryPageReader.MAX_PAGE_SIZE
    }
}
