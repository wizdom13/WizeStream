/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

/** Release every independently owned resource, then rethrow the original failure. */
internal fun runPlaybackCleanup(vararg steps: () -> Unit) {
    var failure: Throwable? = null
    for (step in steps) {
        try {
            step()
        } catch (error: Throwable) {
            val first = failure
            if (first == null) {
                failure = error
            } else if (first !== error) {
                first.addSuppressed(error)
            }
        }
    }
    failure?.let { throw it }
}
