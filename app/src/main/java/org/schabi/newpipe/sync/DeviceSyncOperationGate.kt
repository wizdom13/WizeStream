/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.sync

/**
 * The manager still serializes protocol operations on its monitor. A separate gate lets
 * retirement interrupt the owning thread before acquiring that monitor and prevents a
 * queued operation from starting while stop or trust reset is pending.
 */
internal class DeviceSyncOperationGate {
    private class Operation(val thread: Thread, var cancelled: Boolean = false)

    private val lock = Any()
    private var active: Operation? = null
    private var retirements = 0

    fun <T> run(action: () -> T): T {
        val operation = synchronized(lock) {
            check(active == null) { "Device Sync operation already active" }
            if (retirements > 0) throw InterruptedException("Device synchronization is stopping")
            Operation(Thread.currentThread()).also { active = it }
        }
        try {
            requireActive()
            val result = action()
            requireActive()
            return result
        } finally {
            synchronized(lock) {
                if (active === operation) active = null
            }
        }
    }

    fun requireActive() {
        val cancelled = synchronized(lock) { active?.cancelled == true || retirements > 0 }
        if (cancelled) throw InterruptedException("Device synchronization is stopping")
        DeviceSyncTransportRecovery.requireActive()
    }

    fun <T> retire(action: () -> T): T {
        synchronized(lock) {
            retirements++
            active?.let { operation ->
                operation.cancelled = true
                if (operation.thread !== Thread.currentThread()) operation.thread.interrupt()
            }
        }
        try {
            return action()
        } finally {
            synchronized(lock) { retirements-- }
        }
    }
}
