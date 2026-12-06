/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.playlist

import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/** A small, deduplicated work queue with no retained playlist rows. */
internal class PlaylistArtworkRepairQueue<T>(
    private val executor: Executor,
    private val capacity: Int
) {
    private val pending = mutableSetOf<T>()

    fun offer(key: T, action: () -> Unit): Boolean {
        synchronized(pending) {
            if (pending.size >= capacity || !pending.add(key)) return false
        }
        return try {
            executor.execute {
                try {
                    action()
                } finally {
                    synchronized(pending) { pending.remove(key) }
                }
            }
            true
        } catch (_: RejectedExecutionException) {
            synchronized(pending) { pending.remove(key) }
            false
        }
    }
}

/** Avoid repeated failed/empty lookups when a user revisits the same playlist. */
internal class PlaylistArtworkLookupCooldown(
    private val elapsed: () -> Long,
    private val capacity: Int = 128,
    private val intervalMillis: Long = 300_000
) {
    private val attempts = LinkedHashMap<LocalPlaylistUploaderKey, Long>()

    @Synchronized
    fun tryStart(key: LocalPlaylistUploaderKey): Boolean {
        val now = elapsed()
        val previous = attempts[key]
        if (previous != null && now - previous < intervalMillis) return false
        attempts.remove(key)
        if (attempts.size >= capacity) attempts.remove(attempts.keys.first())
        attempts[key] = now
        return true
    }
}
