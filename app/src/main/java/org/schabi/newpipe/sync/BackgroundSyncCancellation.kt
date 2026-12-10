/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.sync

/** Cancellation belongs to one WorkManager invocation, never to another manager operation. */
internal class BackgroundSyncCancellation {
    private val lock = Any()
    private var owner: Thread? = null
    private var stopped = false
    private var interruptedOwner = false

    fun <T> run(action: () -> T): T {
        synchronized(lock) {
            check(owner == null)
            if (stopped) throw InterruptedException("Background synchronization stopped")
            owner = Thread.currentThread()
        }
        try {
            requireActive()
            val result = action()
            requireActive()
            return result
        } finally {
            synchronized(lock) {
                owner = null
                // A pooled worker must not inherit an interrupt issued by this token.
                if (interruptedOwner) Thread.interrupted()
            }
        }
    }

    fun requireActive() {
        if (synchronized(lock) { stopped }) {
            throw InterruptedException("Background synchronization stopped")
        }
        DeviceSyncTransportRecovery.requireActive()
    }

    fun stop() {
        synchronized(lock) {
            stopped = true
            owner?.let {
                if (it !== Thread.currentThread()) {
                    interruptedOwner = true
                    it.interrupt()
                }
            }
        }
    }
}
