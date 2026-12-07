/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.playqueue.RadioBrowseOrigin

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class RadioStationFinderTest {
    private val station = RadioStation(
        "Radio One",
        "https://radio.example/live",
        stationId = "public-id",
        country = "Lebanon",
        genres = "news,talk",
        source = DirectStreamDescriptor.Source.RADIO_BROWSER
    )
    private val origin = RadioBrowseOrigin("Lebanon", "arabic", "talk")

    @Test
    fun queueRetainsCategoryAndRejectsAnotherProfile() {
        val queue = requireNotNull(RadioPlaybackQueue.create(listOf(station), station, "profile-a", origin))
        val item = requireNotNull(queue.item)
        val target = requireNotNull(RadioStationFinder.target(item, "profile-a"))
        assertEquals(RadioFilters(country = "Lebanon", language = "arabic", genre = "talk"), target.category)
        assertNull(RadioStationFinder.target(item, "profile-b"))
        assertNull(RadioStationFinder.target(PlayQueueItem.liveTv("TV", "https://tv.example/live.m3u8", "", "application/x-mpegURL", null), "profile-a"))
    }

    @Test
    fun savedStationWinsWithoutNetworkEvenIfRenamed() {
        val target = requireNotNull(RadioStationFinder.target(station.queueItem("profile"), "profile"))
        val saved = listOf(station.copy(name = "Renamed"))
        val result = RadioStationFinder.locate(target, saved, RadioSavedSortOrder.MANUAL) {
            error("Saved lookup must not query directory")
        }
        assertTrue(result.saved)
        assertEquals(0, target.indexIn(result.stations))
    }

    @Test
    fun directoryUsesCapturedCategoryThenNameFallbackAndExactIdentity() {
        val item = station.queueItem("profile").apply {
            directStreamDescriptor = directStreamDescriptor!!.copy(radioBrowseOrigin = origin)
        }
        val target = requireNotNull(RadioStationFinder.target(item, "profile"))
        val sameName = station.copy(url = "https://other.example/live", stationId = "other")
        val moved = station.copy(url = "https://new.example/live")
        val queries = mutableListOf<RadioFilters>()
        val result = RadioStationFinder.locate(target, emptyList(), RadioSavedSortOrder.MANUAL) {
            queries += it
            if (queries.size == 1) listOf(sameName) else listOf(sameName, moved)
        }
        assertEquals(listOf(target.category, RadioFilters(name = station.name)), queries)
        assertFalse(result.saved)
        assertEquals(1, target.indexIn(result.stations))
    }

    @Test
    fun customStationNeverLeaksItsNameToDirectory() {
        val item = station.copy(source = DirectStreamDescriptor.Source.CUSTOM, stationId = "").queueItem("profile")
        val target = requireNotNull(RadioStationFinder.target(item, "profile"))
        val result = RadioStationFinder.locate(target, emptyList(), RadioSavedSortOrder.MANUAL) {
            error("Custom name must never be sent to directory")
        }
        assertTrue(result.saved)
        assertEquals(-1, target.indexIn(result.stations))
    }
}
