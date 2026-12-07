/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

/** Main-thread owner of the displayed session and a speculative first-page replacement. */
internal class KioskRefreshSessions<T : Any>(
    private val isCurrent: (T) -> Boolean,
    private val retire: (T) -> Unit
) {
    var active: T? = null
        private set
    private var candidate: T? = null

    fun replace(session: T) {
        clear()
        active = session
    }

    fun stage(session: T) {
        cancel()
        candidate = session
    }

    /** Publish only after the fragment has accepted the corresponding listing. */
    fun commit(): Boolean {
        val next = candidate ?: return false
        if (active?.let(isCurrent) != true || !isCurrent(next)) {
            cancel()
            return false
        }
        candidate = null
        active?.let(retire)
        active = next
        return true
    }

    fun cancel() {
        candidate?.let(retire)
        candidate = null
    }

    fun clear() {
        cancel()
        active?.let(retire)
        active = null
    }
}
