package org.schabi.newpipe.player.autoplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoplaySettingsTest {
    @Test
    fun durationModesKeepExplicitLimitsAndUnknownDurationsSeparate() {
        assertFalse(AutoplaySettings().allowsDuration(200, 7_200))
        assertTrue(AutoplaySettings(durationLimit = 0).allowsDuration(200, 7_200))
        assertFalse(AutoplaySettings(durationLimit = 300).allowsDuration(200, -1))
        assertTrue(AutoplaySettings(durationLimit = 300).allowsDuration(200, 300))
        assertFalse(AutoplaySettings(durationLimit = 300).allowsDuration(200, 301))
    }

    @Test
    fun dedicatedModesDoNotReadPersonalTaste() {
        assertFalse(AutoplaySettings(mode = AutoplaySettings.Mode.MUSIC).permitsPersonalization())
        assertFalse(AutoplaySettings(mode = AutoplaySettings.Mode.SAME_CHANNEL).permitsPersonalization())
        assertFalse(AutoplaySettings(mode = AutoplaySettings.Mode.RELATED).permitsPersonalization())
        assertTrue(AutoplaySettings(mode = AutoplaySettings.Mode.AUTOMATIC).permitsPersonalization())
    }
}
