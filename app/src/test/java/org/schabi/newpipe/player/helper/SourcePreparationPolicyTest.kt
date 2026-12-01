/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.helper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourcePreparationPolicyTest {
    @Test
    fun defaultKeepsPreviousAndNextWhileOffPreparesOnlyCurrent() {
        assertEquals(listOf(1, 3), SourcePreparationPolicy.neighborIndices(5, 2, 1))
        assertEquals(listOf(3, 0), SourcePreparationPolicy.neighborIndices(5, 4, 1))
        assertTrue(SourcePreparationPolicy.neighborIndices(5, 2, 0).isEmpty())
        assertEquals(1, SourcePreparationPolicy.maximumLoaders(0))
    }

    @Test
    fun lookaheadIsBoundedDeduplicatedAndNeverIncludesCurrent() {
        assertEquals(listOf(3, 0, 1), SourcePreparationPolicy.neighborIndices(5, 4, 99))
        assertEquals(listOf(0), SourcePreparationPolicy.neighborIndices(2, 1, 2))
        assertTrue(SourcePreparationPolicy.neighborIndices(1, 0, 2).isEmpty())
        assertTrue(SourcePreparationPolicy.neighborIndices(0, 0, 2).isEmpty())
        assertTrue(SourcePreparationPolicy.neighborIndices(5, -1, 2).isEmpty())
        assertEquals(4, SourcePreparationPolicy.maximumLoaders(99))
    }
}
