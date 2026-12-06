/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.R
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor
import org.schabi.newpipe.util.ServiceVisibility

class RadioHistoryActionsTest {
    @Test
    fun realDetailsAndGenresWinOverFallbackLabels() {
        val custom = RadioStation("Fixture radio", "https://example.invalid/radio", source = DirectStreamDescriptor.Source.CUSTOM)
        val labels: (Int) -> String = { if (it == R.string.radio_custom_station_details) "Custom station" else "Radio station" }
        assertEquals("Custom station", RadioStationDetails.label(custom, labels))
        assertEquals("Radio station", RadioStationDetails.label(custom.copy(source = DirectStreamDescriptor.Source.UNKNOWN), labels))
        assertEquals("Jazz", RadioStationDetails.label(custom.copy(details = "Jazz", genres = "News"), labels))
        assertEquals("Jazz, News", RadioStationDetails.label(custom.copy(genres = "Jazz, jazz, News"), labels))
        assertEquals("", custom.details)
        assertEquals("", custom.genres)
    }

    @Test
    fun songSearchOnlyOffersVisibleAvailableSupportedServices() {
        val entries = listOf(
            ServiceVisibility.Entry("a", 0, "YouTube"),
            ServiceVisibility.Entry("b", 1, "Hidden", isVisible = false),
            ServiceVisibility.Entry("c", 2, "Unavailable", isAvailable = false),
            ServiceVisibility.Entry("d", 3, "No search"),
            ServiceVisibility.Entry("e", 0, "Music alias", isYoutubeMusic = true),
            ServiceVisibility.Entry("f", 4, "Supported"),
            ServiceVisibility.Entry("g", 4, "Duplicate")
        )
        assertEquals(listOf("YouTube", "Supported"), eligibleRadioSearchTargets(entries) { it != 3 }.map { it.name })
        assertEquals(listOf(4), eligibleRadioSearchTargets(entries) { it == 4 }.map { it.serviceId })
    }

    @Test
    fun songSearchUsesTheRecordedTrackTextWithoutControlCharacters() {
        assertEquals("Artist - Song", RadioTrackMetadata.clean(" Artist\n- Song "))
    }
}
