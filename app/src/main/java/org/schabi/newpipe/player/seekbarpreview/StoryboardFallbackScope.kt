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
        /** Reject geometry whose products cannot be represented by the bitmap crop API. */
        @JvmStatic
        fun isValid(frameset: Frameset): Boolean {
            val columns = frameset.framesPerPageX
            val rows = frameset.framesPerPageY
            val width = frameset.frameWidth
            val height = frameset.frameHeight
            return frameset.durationPerFrame > 0 &&
                frameset.totalCount > 0 &&
                columns > 0 && rows > 0 && width > 0 && height > 0 &&
                columns.toLong() * rows <= Int.MAX_VALUE &&
                columns.toLong() * width <= Int.MAX_VALUE &&
                rows.toLong() * height <= Int.MAX_VALUE &&
                !frameset.urls.isNullOrEmpty()
        }

        @JvmStatic
        fun boundsAt(frameset: Frameset, position: Int): IntArray {
            // Compute the actual frame index first. Frameset.getFrameBoundsAt uses
            // an inclusive endpoint and (totalCount + 1) in Int arithmetic.
            val frame = (position.coerceAtLeast(0).toLong() / frameset.durationPerFrame)
                .coerceAtMost(frameset.totalCount - 1L)
            val columns = frameset.framesPerPageX
            val perPage = columns.toLong() * frameset.framesPerPageY
            val relative = frame % perPage
            val left = ((relative % columns) * frameset.frameWidth).toInt()
            val top = ((relative / columns) * frameset.frameHeight).toInt()
            return intArrayOf(
                (frame / perPage).toInt(),
                left,
                top,
                left + frameset.frameWidth,
                top + frameset.frameHeight
            )
        }
    }
}
