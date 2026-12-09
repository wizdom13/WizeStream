/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioArtworkPickerStateTest {
    private val first = RadioArtworkPickerState.Target("profile-a", "https://radio.example/a")
    private val second = RadioArtworkPickerState.Target("profile-b", "https://radio.example/b")

    @Test
    fun retiredResultCannotBeAssignedToAnotherProfileOrRevived() {
        val state = RadioArtworkPickerState()
        assertTrue(state.begin(first))
        state.retireUnless { it == second.profileId }
        assertFalse(state.begin(second))
        state.retireUnless { it == first.profileId }
        assertNull(state.consume())
        assertTrue(state.begin(second))
        assertEquals(second, state.consume())
    }

    @Test
    fun recreatedPickerRetainsOriginalTargetAndRetirement() {
        val original = RadioArtworkPickerState()
        assertTrue(original.begin(first))
        val recreated = RadioArtworkPickerState()
        recreated.restore(requireNotNull(original.pending), original.retired)
        assertFalse(recreated.begin(second))
        assertEquals(first, recreated.consume())
        original.retireUnless { false }
        recreated.restore(requireNotNull(original.pending), original.retired)
        assertNull(recreated.consume())
        assertNull(recreated.pending)
    }

    @Test
    fun completedOrCancelledPickerReleasesItsSlot() {
        val state = RadioArtworkPickerState()
        assertTrue(state.begin(first))
        assertEquals(first, state.consume())
        assertNull(state.consume())
        assertTrue(state.begin(second))
    }
}
