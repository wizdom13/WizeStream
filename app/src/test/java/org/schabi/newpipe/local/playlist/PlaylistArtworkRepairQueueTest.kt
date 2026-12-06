/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.playlist

import io.reactivex.rxjava3.processors.PublishProcessor
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistArtworkRepairQueueTest {
    @Test
    fun rowsAreEmittedBeforeOptionalRepairCompletes() {
        val tasks = ArrayDeque<Runnable>()
        val queue = PlaylistArtworkRepairQueue<String>(Executor { tasks.addLast(it) }, 2)
        val source = PublishProcessor.create<List<String>>()
        var repairs = 0
        val observer = source.doAfterNext { rows ->
            queue.offer(rows.first()) { repairs++ }
        }.test()

        source.onNext(listOf("playlist A"))
        observer.assertValue(listOf("playlist A"))
        assertEquals(0, repairs)
        source.onNext(listOf("playlist B"))
        observer.assertValues(listOf("playlist A"), listOf("playlist B"))
        assertEquals(2, tasks.size)

        tasks.removeFirst().run()
        assertEquals(1, repairs)
        observer.assertNoErrors()
        observer.cancel()
    }

    @Test
    fun queueDeduplicatesPendingWorkAndReleasesCapacityAfterCompletion() {
        val tasks = ArrayDeque<Runnable>()
        val queue = PlaylistArtworkRepairQueue<String>(Executor { tasks.addLast(it) }, 2)
        assertTrue(queue.offer("a") {})
        assertFalse(queue.offer("a") {})
        assertTrue(queue.offer("b") {})
        assertFalse(queue.offer("c") {})
        tasks.removeFirst().run()
        assertTrue(queue.offer("c") {})
    }

    @Test
    fun repeatLookupIsDelayedAndCooldownStorageIsBounded() {
        var now = 0L
        val cooldown = PlaylistArtworkLookupCooldown({ now }, capacity = 2, intervalMillis = 100)
        val a = LocalPlaylistUploaderKey(0, "a")
        val b = LocalPlaylistUploaderKey(0, "b")
        val c = LocalPlaylistUploaderKey(0, "c")
        assertTrue(cooldown.tryStart(a))
        assertFalse(cooldown.tryStart(a))
        now = 100
        assertTrue(cooldown.tryStart(a))
        assertTrue(cooldown.tryStart(b))
        assertTrue(cooldown.tryStart(c))
        assertTrue(cooldown.tryStart(a))
    }
}
