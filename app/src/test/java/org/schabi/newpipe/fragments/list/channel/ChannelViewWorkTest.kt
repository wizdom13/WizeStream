/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.channel

import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.subjects.PublishSubject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelViewWorkTest {
    @Test
    fun releasingTheViewCancelsReadsObserversAndClickListeners() {
        val work = ChannelViewWork()
        val subscriptions = PublishSubject.create<Int>()
        var updates = 0
        var cancelledLoads = 0
        var cancelledClicks = 0
        work.observations.add(subscriptions.subscribe { updates++ })
        work.replaceLoad(Disposable.fromAction { cancelledLoads++ })
        work.replaceSubscribeButton(Disposable.fromAction { cancelledClicks++ })
        subscriptions.onNext(1)

        work.clear()
        work.clear()
        subscriptions.onNext(2)

        assertFalse(subscriptions.hasObservers())
        assertEquals(1, updates)
        assertEquals(1, cancelledLoads)
        assertEquals(1, cancelledClicks)

        work.observations.add(subscriptions.subscribe { updates++ })
        subscriptions.onNext(3)
        assertTrue(subscriptions.hasObservers())
        assertEquals(2, updates)
        work.clear()
    }

    @Test
    fun changingTheSubscriptionObserverDoesNotCancelTheChannelLoad() {
        val work = ChannelViewWork()
        val load = Disposable.empty()
        val click = Disposable.empty()
        work.replaceLoad(load)
        work.replaceSubscribeButton(click)
        work.clearObservers()
        assertFalse(load.isDisposed)
        assertTrue(click.isDisposed)
        work.clear()
        assertTrue(load.isDisposed)
    }
}
