/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playback

import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.subjects.SingleSubject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceLoadSubscriptionsTest {
    @Test
    fun terminalLoadsLeaveOnlyActiveObservers() {
        val owner = CompositeDisposable()
        val pending = SingleSubject.create<Int>()
        val values = mutableListOf<Int>()
        val errors = mutableListOf<Throwable>()
        val failure = IllegalStateException("fixture")
        assertTrue(SourceLoadSubscriptions.subscribe(owner, pending, { values.add(it) }, { errors.add(it) }))
        repeat(500) { value ->
            assertTrue(SourceLoadSubscriptions.subscribe(owner, Single.just(value), { values.add(it) }, { errors.add(it) }))
            assertEquals(1, owner.size())
        }
        assertTrue(SourceLoadSubscriptions.subscribe(owner, Single.error<Int>(failure), { values.add(it) }, { errors.add(it) }))
        assertEquals(1, owner.size())
        assertEquals(listOf(failure), errors)
        pending.onSuccess(500)
        assertEquals(0, owner.size())
        assertEquals((0..500).toList(), values)
    }

    @Test
    fun clearingCancelsPendingLoadsAndDisposalRejectsNewOnes() {
        val owner = CompositeDisposable()
        val pending = SingleSubject.create<Int>()
        val values = mutableListOf<Int>()
        val errors = mutableListOf<Throwable>()
        assertTrue(SourceLoadSubscriptions.subscribe(owner, pending, { values.add(it) }, { errors.add(it) }))
        assertTrue(pending.hasObservers())
        owner.clear()
        assertFalse(pending.hasObservers())
        pending.onSuccess(1)
        assertTrue(values.isEmpty())
        assertEquals(0, owner.size())

        val next = SingleSubject.create<Int>()
        assertTrue(SourceLoadSubscriptions.subscribe(owner, next, { values.add(it) }, { errors.add(it) }))
        owner.dispose()
        assertFalse(next.hasObservers())
        val rejected = SingleSubject.create<Int>()
        assertFalse(SourceLoadSubscriptions.subscribe(owner, rejected, { values.add(it) }, { errors.add(it) }))
        assertFalse(rejected.hasObservers())
        assertTrue(errors.isEmpty())
    }
}
