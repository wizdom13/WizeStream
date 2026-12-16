/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.App
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.history.dao.StreamHistoryDAO
import org.schabi.newpipe.local.history.HistoryQueueWindows
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

/** Keep order by ID across progress updates. Only visited pages enter the player timeline. */
internal class HistoryPlayQueue private constructor(
    private val profile: String,
    private val ids: LongArray,
    private var first: Int,
    private var end: Int,
    start: Int,
    items: LazyQueueItems,
    private var packedWindow: HistoryMetadataWindow? = null
) : PlayQueue(start - first, items) {
    @Transient
    private var pending: Disposable? = null

    private var failed = false

    override fun isComplete(): Boolean = failed || end == ids.size && (!isShuffled || first == 0)

    override fun hasLoadError(): Boolean = failed

    @Synchronized
    override fun fetch() {
        if (!isComplete()) load(end == ids.size)
    }

    @Synchronized
    override fun setIndex(index: Int) {
        super.setIndex(index)
        if (failed) return
        if (!isShuffled && first > 0 && getIndex() < LOOKAHEAD) {
            load(true)
        } else if (size() - getIndex() <= LOOKAHEAD) {
            fetch()
        }
    }

    @Synchronized
    private fun load(backward: Boolean) {
        if (isDisposed || pending?.isDisposed == false) return
        val from = if (backward) maxOf(0, first - PAGE) else end
        val to = if (backward) first else minOf(ids.size, end + PAGE)
        if (from >= to) return
        val window = packedWindow ?: HistoryMetadataWindow().also { packedWindow = it }
        val app = App.instance
        val privateMode = IncognitoMode.isEnabled(app)
        val ticket = IncognitoMode.captureSession(app, privateMode)
        fun current() = IncognitoMode.isSessionCurrent(app, ticket, privateMode) &&
            ProfileManager.getActiveProfileId(app) == profile
        pending = Single.defer {
            check(current())
            page(NewPipeDatabase.getInstance(app).streamHistoryDAO(), profile, ids, from, to, window)
        }.subscribeOn(Schedulers.io()).observeOn(AndroidSchedulers.mainThread()).subscribe({ items ->
            synchronized(this) {
                pending = null
                if (isDisposed) return@synchronized
                if (!current()) {
                    stopPaging()
                } else if (backward) {
                    first = from
                    PlayQueue.HistoryPages.prepend(this, items)
                } else {
                    end = to
                    appendFromSource(items)
                }
            }
        }, { stopPaging() })
    }

    @Synchronized
    private fun stopPaging() {
        pending = null
        if (isDisposed) return
        failed = true
        notifyChange()
    }

    @Synchronized
    override fun dispose() {
        pending?.dispose()
        pending = null
        super.dispose()
    }

    companion object {
        private const val PAGE = HistoryQueueWindows.PAGE_SIZE
        private const val LOOKAHEAD = 8
        private const val serialVersionUID = 1L

        @JvmStatic
        fun sameSelection(left: PlayQueue, right: PlayQueue): Boolean = left is HistoryPlayQueue &&
            right is HistoryPlayQueue && left.profile == right.profile && left.first == right.first &&
            left.end == right.end && left.failed == right.failed && left.ids.contentEquals(right.ids)

        fun start(dao: StreamHistoryDAO, profile: String, ids: LongArray, start: Int): Single<PlayQueue> {
            require(start in ids.indices)
            val from = (start - PAGE / 2).coerceIn(0, maxOf(0, ids.size - PAGE))
            val to = minOf(ids.size, from + PAGE)
            val window = HistoryMetadataWindow()
            return page(dao, profile, ids, from, to, window).map { HistoryPlayQueue(profile, ids, from, to, start, it, window) }
        }

        private fun page(
            dao: StreamHistoryDAO,
            profile: String,
            ids: LongArray,
            from: Int,
            to: Int,
            window: HistoryMetadataWindow
        ): Single<LazyQueueItems> {
            val requested = List(to - from) { ids[from + it] }
            return dao.getQueueWindowForProfile(profile, requested).map { rows ->
                val byId = rows.associateBy { it.streamId }
                check(byId.size == requested.size) { "History selection changed" }
                LazyQueueItems.fromPackedSeeds(requested.map { QueueItemSeed.from(checkNotNull(byId[it])) }, window)
            }
        }
    }
}
