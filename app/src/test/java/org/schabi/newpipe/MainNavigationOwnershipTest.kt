/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainNavigationOwnershipTest {
    @Test
    fun lateHomeTeardownCannotReleaseReplacementOwner() {
        val ownership = MainNavigationOwnership()
        val first = Any()
        val replacement = Any()
        assertTrue(ownership.claim(first))
        assertFalse(ownership.claim(first))
        assertTrue(ownership.claim(replacement))
        assertFalse(ownership.release(first))
        assertFalse(ownership.owns(first))
        assertTrue(ownership.owns(replacement))
        assertTrue(ownership.release(replacement))
        assertFalse(ownership.owns(replacement))
    }

    @Test
    fun searchAndHomeCanTransferTheSharedNavigationWithoutRevivingOldLeases() {
        val ownership = MainNavigationOwnership()
        val home = Any()
        val search = Any()
        ownership.claim(home)
        ownership.claim(search)
        assertFalse(ownership.release(home))
        assertTrue(ownership.owns(search))
        assertTrue(ownership.claim(home))
        assertFalse(ownership.release(search))
        assertTrue(ownership.owns(home))
    }
}
