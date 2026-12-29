package org.schabi.newpipe.local.actions

import android.os.SystemClock

/** Volatile, bounded undo journal; only operations with concurrency guards should be registered. */
internal class UndoHistory(
    private val capacity: Int = 20,
    private val maxAgeMillis: Long = 5 * 60_000L,
    private val maxWeight: Int = RecentUndoActions.MAX_WEIGHT
) {
    data class Summary(val id: Long, val title: String)

    private data class Entry(
        val id: Long,
        val profile: String,
        val title: String,
        val timestamp: Long,
        val undo: () -> Boolean,
        var claimed: Boolean = false,
        val weight: Int = 1
    )
    private val entries = ArrayDeque<Entry>()
    private var nextId = 0L

    @Synchronized
    fun record(profile: String, title: String, undo: () -> Boolean, now: Long, weight: Int = 1): Long {
        require(weight in 1..maxWeight)
        prune(now)
        val entry = Entry(++nextId, profile, title.take(150), now, undo, weight = weight)
        entries.addFirst(entry)
        while (entries.size > capacity || entries.sumOf { it.weight } > maxWeight) entries.removeLast()
        return entry.id
    }

    @Synchronized
    fun snapshot(profile: String, now: Long): List<Summary> {
        prune(now)
        return entries.filter { it.profile == profile && !it.claimed }.map { Summary(it.id, it.title) }
    }

    @Synchronized
    fun claim(id: Long, profile: String, now: Long): (() -> Boolean)? {
        prune(now)
        val item = entries.firstOrNull { it.id == id && it.profile == profile && !it.claimed }
            ?: return null
        item.claimed = true
        return item.undo
    }

    @Synchronized
    fun finish(id: Long, success: Boolean) {
        val item = entries.firstOrNull { it.id == id } ?: return
        if (success) entries.remove(item) else item.claimed = false
    }

    private fun prune(now: Long) {
        entries.removeAll { it.timestamp > now || now - it.timestamp > maxAgeMillis }
    }
}

internal object RecentUndoActions {
    const val MAX_WEIGHT = 10_000
    private val store = UndoHistory()

    @JvmStatic
    fun record(profile: String, title: String, undo: () -> Boolean): Long {
        return store.record(profile, title, undo, SystemClock.elapsedRealtime())
    }

    fun recordBatch(profile: String, title: String, weight: Int, undo: () -> Boolean): Long = store.record(profile, title, undo, SystemClock.elapsedRealtime(), weight)

    @JvmStatic
    fun snapshot(profile: String): List<UndoHistory.Summary> {
        return store.snapshot(profile, SystemClock.elapsedRealtime())
    }

    @JvmStatic
    fun claim(id: Long, profile: String): (() -> Boolean)? {
        return store.claim(id, profile, SystemClock.elapsedRealtime())
    }

    @JvmStatic
    fun finish(id: Long, success: Boolean) = store.finish(id, success)
}

/** Recheck the active profile on the worker, not just when the dialog claims an action. */
internal fun executeRecentUndo(expectedProfile: String, activeProfile: () -> String, undo: () -> Boolean): Boolean = activeProfile() == expectedProfile && undo()
