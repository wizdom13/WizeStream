/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.seekbarpreview

import org.schabi.newpipe.extractor.stream.Frameset

/** A failed preferred page must not permanently retire its entire quality. */
internal class StoryboardFallbackScope {
    private var failedPage: Int? = null

    fun recordFailure(preferred: Frameset, position: Int) {
        failedPage = boundsAt(preferred, position)[0]
    }

    fun shouldRestore(preferred: Frameset, position: Int): Boolean {
        val previous = failedPage ?: return false
        if (boundsAt(preferred, position)[0] == previous) return false
        clear()
        return true
    }

    fun clear() {
        failedPage = null
    }

    companion object {
        @JvmStatic
        fun boundsAt(frameset: Frameset, position: Int): IntArray {
            // Frameset's endpoint is inclusive; clamp to the last actual frame instead.
            val lastFrameMs = (frameset.totalCount - 1L) * frameset.durationPerFrame
            return frameset.getFrameBoundsAt(position.coerceAtLeast(0).toLong().coerceAtMost(lastFrameMs))
        }
    }
}
