/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.helper

object SourcePreparationPolicy {
    /** At most two next items and one previous item; the current item is always loaded separately. */
    @JvmStatic
    fun neighborIndices(size: Int, current: Int, ahead: Int): List<Int> {
        if (size <= 1 || current !in 0 until size || ahead <= 0) return emptyList()
        return buildList {
            if (current > 0) add(current - 1)
            for (offset in 1..ahead.coerceAtMost(2)) add((current + offset) % size)
        }.filter { it != current }.distinct()
    }

    @JvmStatic
    fun maximumLoaders(ahead: Int): Int = if (ahead <= 0) 1 else ahead.coerceAtMost(2) + 2
}
