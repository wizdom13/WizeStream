/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class NewSettingStateTest {
    @Test
    fun unseenSettingsSurviveUpdatesUntilAcknowledged() {
        val baseline = NewSettingState(1, setOf("a"), emptySet())
        val second = baseline.update(2, setOf("a", "b"))
        assertEquals(setOf("b"), second.unseen)
        val third = second.update(3, setOf("a", "b", "c"))
        assertEquals(setOf("b", "c"), third.unseen)
        assertEquals(setOf("c"), third.acknowledge("b").update(4, setOf("a", "b", "c")).unseen)
    }

    @Test
    fun sameVersionDeviceChangesAndDowngradesDoNotCreateFalseNewSettings() {
        val baseline = NewSettingState(2, setOf("a"), setOf("a"))
        val sameVersion = baseline.update(2, setOf("a", "tablet"))
        assertEquals(setOf("a"), sameVersion.unseen)
        assertEquals(sameVersion, sameVersion.update(1, setOf("a")))
        assertEquals(setOf("a"), sameVersion.update(3, setOf("a", "tablet")).unseen)
    }
}
