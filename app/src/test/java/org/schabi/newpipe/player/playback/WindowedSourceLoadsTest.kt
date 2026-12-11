/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playback

import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.subjects.SingleSubject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowedSourceLoadsTest {
    @Test
    fun stalledLoadsAreRetiredAsSelectionMovesWithoutCancelingTheCurrentWindow() {
        val loads = WindowedSourceLoads<Any, Int>()
        val items = List(1000) { Any() }
        val requests = List(items.size) { SingleSubject.create<Int>() }
        val results = mutableListOf<Int>()
        for (index in 0 until items.size - 3) {
            val neighbors = items.subList(index + 1, index + 4)
            loads.retainWindow(items[index], neighbors)
            for (position in index..index + 3) {
                loads.subscribe(items[position], requests[position], { results.add(it) }, { throw AssertionError(it) })
            }
            assertEquals(4, loads.size())
            if (index > 0) {
                assertFalse(requests[index - 1].hasObservers())
                requests[index - 1].onSuccess(index - 1)
            }
            assertTrue(requests[index].hasObservers())
        }
        assertTrue(results.isEmpty())
        requests.last().onSuccess(999)
        assertEquals(listOf(999), results)
        assertEquals(3, loads.size())
    }

    @Test
    fun clearAndDisposeRetireOwnersAndSynchronousCompletionDoesNotLeak() {
        val loads = WindowedSourceLoads<Any, Int>()
        val key = Any()
        val pending = SingleSubject.create<Int>()
        val results = mutableListOf<Int>()
        val failure = IllegalStateException("fixture")
        val errors = mutableListOf<Throwable>()
        assertTrue(loads.subscribe(key, pending, { results.add(it) }, { errors.add(it) }))
        assertFalse(loads.subscribe(key, Single.just(2), { results.add(it) }, { errors.add(it) }))
        loads.clear()
        assertFalse(pending.hasObservers())
        pending.onSuccess(1)
        assertTrue(loads.subscribe(key, Single.just(2), { results.add(it) }, { errors.add(it) }))
        assertEquals(listOf(2), results)
        assertEquals(0, loads.size())
        assertTrue(loads.subscribe(key, Single.error<Int>(failure), { results.add(it) }, { errors.add(it) }))
        assertEquals(listOf(failure), errors)
        assertEquals(0, loads.size())
        val next = SingleSubject.create<Int>()
        assertTrue(loads.subscribe(key, next, { results.add(it) }, { errors.add(it) }))
        loads.dispose()
        assertFalse(next.hasObservers())
        assertFalse(loads.subscribe(key, Single.just(3), { results.add(it) }, { errors.add(it) }))
        assertEquals(0, loads.size())
    }
}
