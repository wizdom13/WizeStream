package org.schabi.newpipe.profiles

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickProfileToolbarTest {
    @Test
    fun onlyShowsWhenEnabledOnMainScreenOutsideContextualSearch() {
        for (mainScreen in listOf(false, true)) {
            for (contextualSearch in listOf(false, true)) {
                assertFalse(QuickProfileToolbar.shouldShow(false, mainScreen, contextualSearch))
            }
        }
        assertFalse(QuickProfileToolbar.shouldShow(true, false, false))
        assertFalse(QuickProfileToolbar.shouldShow(true, false, true))
        assertFalse(QuickProfileToolbar.shouldShow(true, true, true))
        assertTrue(QuickProfileToolbar.shouldShow(true, true, false))
    }
}
