/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.SerialDisposable
import java.time.LocalDate
import java.util.function.BiConsumer
import java.util.function.Consumer
import org.schabi.newpipe.database.stream.StreamStatisticsEntry
import org.schabi.newpipe.local.LocalItemWindowSource
import org.schabi.newpipe.player.playqueue.PlayQueue

/** View-scoped owner. Only the compact index and a bounded number of hydrated windows survive. */
internal class HistoryPagedDisplay(
    private val reader: HistoryIndexedReader,
    private val onInvalidated: Runnable,
    private val onReady: Runnable,
    private val onWindowReady: BiConsumer<Int, Int>,
    private val onError: Consumer<Throwable>
) : LocalItemWindowSource, AutoCloseable {
    private val main = AndroidSchedulers.mainThread()
    private val indexWork = SerialDisposable()
    private val windowWork = SerialDisposable()
    private val queueWork = SerialDisposable()
    private val cache = LinkedHashMap<Int, List<StreamStatisticsEntry>>(MAX_WINDOWS, 0.75f, true)
    private val pending = LinkedHashSet<Int>()
    private var currentIndex: HistorySelectionIndex? = null
    private var activeOffset: Int? = null
    private var generation = 0L
    private var selectionGeneration = 0L
    private var valid = false
    private var closed = false

    override val itemCount: Int get() = currentIndex?.size ?: 0
    override val residentItemCount: Int get() = cache.values.sumOf { it.size }
    fun idAt(position: Int): Long = requireNotNull(currentIndex).idAt(position)
    fun dateAt(position: Int): LocalDate = requireNotNull(currentIndex).dateAt(position)
    fun positionOf(id: Long): Int = currentIndex?.positionOf(id) ?: -1

    fun select(criteria: HistorySelectionCriteria, sortMode: String) {
        if (closed) return
        cancelPlayback()
        indexWork.set(null)
        val selection = ++selectionGeneration
        indexWork.set(
            reader.changes().onBackpressureLatest().observeOn(main, false, 1)
                .switchMapSingle {
                    invalidate()
                    val token = generation
                    reader.readIndex(criteria, sortMode).map { index -> token to index }
                }
                .observeOn(main)
                .subscribe({ (token, index) ->
                    if (!closed && selection == selectionGeneration && token == generation) {
                        currentIndex = index
                        valid = true
                        onReady.run()
                    }
                }, { error ->
                    if (!closed && selection == selectionGeneration) onError.accept(error)
                })
        )
    }

    private fun invalidate() {
        onInvalidated.run()
        valid = false
        generation++
        windowWork.set(null)
        activeOffset = null
        pending.clear()
        cache.clear()
    }

    override fun itemAt(position: Int): StreamStatisticsEntry? {
        if (!valid || position !in 0 until itemCount) return null
        val offset = pageOffset(position)
        return cache[offset]?.getOrNull(position - offset)
    }

    override fun requestItem(position: Int) {
        if (!valid || closed || position !in 0 until itemCount) return
        val offset = pageOffset(position)
        if (cache.containsKey(offset) || activeOffset == offset) return
        pending.remove(offset)
        pending.add(offset)
        // A fast-scroll jump must not queue the entire history behind the current read.
        while (pending.size > MAX_PENDING_WINDOWS) pending.remove(pending.first())
        loadNext()
    }

    private fun loadNext() {
        if (closed || !valid || activeOffset != null || pending.isEmpty()) return
        val index = currentIndex ?: return
        val offset = pending.last()
        pending.remove(offset)
        activeOffset = offset
        val token = generation
        windowWork.set(
            reader.readWindow(index, offset, PAGE_SIZE).observeOn(main).subscribe({ rows ->
                if (!closed && valid && token == generation) {
                    activeOffset = null
                    cache[offset] = rows
                    while (cache.size > MAX_WINDOWS) cache.remove(cache.keys.first())
                    onWindowReady.accept(offset, rows.size)
                    loadNext()
                }
            }, { error ->
                if (!closed && valid && token == generation) {
                    activeOffset = null
                    onError.accept(error)
                    loadNext()
                }
            })
        )
    }

    fun requestQueue(start: Int, enqueue: Boolean, callback: Consumer<PlayQueue>, failure: Consumer<Throwable>) {
        val index = currentIndex ?: return
        if (!valid || closed || start !in 0 until index.size) return
        // A database progress update may refresh the display; explicit playback still owns the
        // selection captured at the click. A changed filter or retired view cancels that action.
        val selection = selectionGeneration
        val work = if (enqueue) reader.readQueue(index, start) else reader.startQueue(index, start)
        queueWork.set(
            work.observeOn(main).subscribe({ queue ->
                if (!closed && selection == selectionGeneration) callback.accept(queue)
            }, { error ->
                if (!closed && selection == selectionGeneration) failure.accept(error)
            })
        )
    }

    fun cancelPlayback() {
        queueWork.set(null)
    }

    override fun close() {
        if (closed) return
        closed = true
        valid = false
        generation++
        selectionGeneration++
        indexWork.dispose()
        windowWork.dispose()
        queueWork.dispose()
        cache.clear()
        pending.clear()
        activeOffset = null
        currentIndex = null
    }

    private fun pageOffset(position: Int): Int = position / PAGE_SIZE * PAGE_SIZE

    companion object {
        const val PAGE_SIZE = 100
        const val MAX_WINDOWS = 3
        private const val MAX_PENDING_WINDOWS = 4
    }
}
