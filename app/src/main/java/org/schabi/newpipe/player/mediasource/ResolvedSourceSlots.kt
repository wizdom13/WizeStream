/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasource

/** Tracks only resolved slots; the logical playlist can be much larger than this set. */
internal class ResolvedSourceSlots {
    private var resolved = linkedSetOf<Int>()

    fun replace(index: Int, isResolved: Boolean) {
        if (isResolved) {
            resolved.add(index)
        } else {
            resolved.remove(index)
        }
    }

    fun remove(index: Int) {
        resolved = resolved.asSequence().filter { it != index }
            .map { if (it > index) it - 1 else it }
            .toCollection(linkedSetOf())
    }

    fun move(from: Int, to: Int) {
        if (from == to) return
        resolved = resolved.mapTo(linkedSetOf()) { index ->
            when {
                index == from -> to
                from < to && index in (from + 1)..to -> index - 1
                from > to && index in to until from -> index + 1
                else -> index
            }
        }
    }

    fun outside(retained: Set<Int>): List<Int> = resolved.filterNot { it in retained }

    fun clear() {
        resolved.clear()
    }

    companion object {
        @JvmStatic
        fun retained(size: Int, current: Int, ahead: Int): Set<Int> {
            if (current !in 0 until size) return emptySet()
            return (org.schabi.newpipe.player.helper.SourcePreparationPolicy.neighborIndices(size, current, ahead) + current).toSet()
        }
    }
}
