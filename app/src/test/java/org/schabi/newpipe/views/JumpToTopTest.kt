// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.views

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JumpToTopTest {
    @Test
    fun onlyAfterAFullScreenWithContentAbove() {
        assertFalse(JumpToTop.eligible(500, 0, true))
        assertFalse(JumpToTop.eligible(499, 500, true))
        assertTrue(JumpToTop.eligible(500, 500, true))
        assertFalse(JumpToTop.eligible(500, 500, false))
    }
}
