/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.themes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidMotionTest {
    @Test
    fun onlyOptInMotionStylesUseExtraAnimations() {
        assertNull(LiquidMotion.plan(MotionStyle.STANDARD, true, false))
        assertNull(LiquidMotion.plan(MotionStyle.NONE, true, false))
        assertTrue(LiquidMotion.plan(MotionStyle.BUBBLE, true, false)!!.bubble)
        assertFalse(LiquidMotion.plan(MotionStyle.SMOOTH, true, false)!!.bubble)
    }

    @Test
    fun reducedMotionAndResourceConstraintsTakePrecedence() {
        MotionStyle.entries.forEach {
            assertNull(LiquidMotion.plan(it, false, false))
            assertNull(LiquidMotion.plan(it, true, true))
        }
    }

    @Test
    fun transitionNeverMakesPagesInvisibleAndResetsSelectedPage() {
        assertEquals(1f, LiquidMotion.pageAlpha(0f), 0f)
        assertEquals(LiquidMotion.pageAlpha(-0.5f), LiquidMotion.pageAlpha(0.5f), 0f)
        assertTrue(LiquidMotion.pageAlpha(5f) >= 0.85f)
    }
}
