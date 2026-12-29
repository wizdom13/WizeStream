// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.helper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleAppearanceTest {
    @Test
    fun validatesAndRoundTripsStyles() {
        val style = requireNotNull(SubtitleAppearance.parse("150,2,#ff8000"))
        assertEquals(0xffff8000.toInt(), style.foreground)
        assertEquals(0xff000000.toInt(), style.backdrop)
        assertEquals(style, SubtitleAppearance.parse(style.encode()))
        assertEquals(0, style.copy(background = 0).backdrop)
        assertEquals(153, style.copy(background = 1).backdrop ushr 24)
    }

    @Test
    fun invalidOrUnsetValuesKeepAndroidDefaults() {
        for (value in listOf(null, "", "49,0,FFFFFF", "201,1,FFFFFF", "100,3,FFFFFF", "100,1,GG1234", "100,1,fff")) {
            assertNull(SubtitleAppearance.parse(value))
        }
    }
}
