/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.sync

/** Coalesces pending listener starts and retires their callbacks when the service stops. */
internal class DeviceSyncListenerStartGate {
    private var generation = 0L
    private var pending = false
    private var destroyed = false

    @Synchronized
    fun schedule(): Long? {
        if (destroyed || pending) return null
        pending = true
        return ++generation
    }

    @Synchronized
    fun isCurrent(ticket: Long): Boolean = !destroyed && ticket == generation

    @Synchronized
    fun complete(ticket: Long) {
        if (ticket == generation) pending = false
    }

    @Synchronized
    fun cancelPending() {
        generation++
        pending = false
    }

    @Synchronized
    fun destroy() {
        destroyed = true
        cancelPending()
    }
}
