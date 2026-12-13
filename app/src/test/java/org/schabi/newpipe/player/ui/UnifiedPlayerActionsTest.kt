package org.schabi.newpipe.player.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedPlayerActionsTest {
    @Test
    fun legacyChapterPreferenceKeepsExistingVisibility() {
        assertEquals(emptySet<String>(), UnifiedPlayerActions.legacyChapterHidden(true))
        assertEquals(setOf("previous_chapter", "next_chapter"), UnifiedPlayerActions.legacyChapterHidden(false))
    }

    @Test
    fun newActionsAppendAndEssentialControlsCannotBeHidden() {
        val order = PortraitPlayerActions.normalize("share,cast,previous_chapter,next_chapter")
        assertEquals(listOf("share", "cast", "previous_chapter", "next_chapter"), order.take(4))
        assertEquals(order.size, order.toSet().size)
        assertTrue(UnifiedPlayerActions.canHide("previous_chapter"))
        assertTrue(UnifiedPlayerActions.canHide("next_chapter"))
        assertFalse(UnifiedPlayerActions.canHide("mute"))
        assertFalse(UnifiedPlayerActions.canHide("fullscreen"))
    }
}
