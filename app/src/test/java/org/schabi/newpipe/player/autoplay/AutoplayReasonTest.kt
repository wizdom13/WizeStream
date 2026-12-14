package org.schabi.newpipe.player.autoplay

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoplayReasonTest {
    @Test
    fun reasonDoesNotClaimPersonalizationWithoutAnAdmission() {
        assertEquals(AutoplayReason.RELATED, AutoplayReason.select(AutoplaySettings(), false, false))
        assertEquals(AutoplayReason.PERSONALIZED, AutoplayReason.select(AutoplaySettings(), true, false))
        assertEquals(AutoplayReason.MUSIC, AutoplayReason.select(AutoplaySettings(), true, true))
        val channel = AutoplaySettings(mode = AutoplaySettings.Mode.SAME_CHANNEL)
        assertEquals(AutoplayReason.SAME_CHANNEL, AutoplayReason.select(channel, false, false))
    }
}
