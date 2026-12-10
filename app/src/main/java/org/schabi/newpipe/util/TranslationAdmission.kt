/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Bound platform translator creation as well as active sessions, not just classifier tasks. */
internal class TranslationAdmission(private val capacity: Int = 4) {
    private val active = AtomicInteger()

    init {
        require(capacity > 0)
    }

    fun tryAcquire(): Lease? {
        while (true) {
            val count = active.get()
            if (count >= capacity) return null
            if (active.compareAndSet(count, count + 1)) return Lease { active.decrementAndGet() }
        }
    }

    class Lease(private val release: () -> Unit) : AutoCloseable {
        private val closed = AtomicBoolean()

        override fun close() {
            if (closed.compareAndSet(false, true)) release()
        }
    }
}
