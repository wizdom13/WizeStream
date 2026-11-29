/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.player.playqueue.PlayQueueItem

class RadioNowPlayingStateTest {
    @Test
    fun duplicateUrlsAreDifferentQueueOccurrencesAndCannotAcceptEachOthersPackets() {
        val station = station()
        val duplicate = station()
        val state = RadioNowPlayingState()
        assertTrue(state.bind(station, "profile-a", "source-a"))
        assertTrue(state.accept(station, "profile-a", "source-a", title("First")))
        assertFalse(state.accept(duplicate, "profile-a", "source-a", title("Wrong station occurrence")))
        assertTrue(state.bind(duplicate, "profile-a", "source-b"))
        assertSame(duplicate, state.value?.station)
        assertNull(state.value?.track)
        assertFalse(state.accept(station, "profile-a", "source-a", title("Late")))
        assertTrue(state.accept(duplicate, "profile-a", "source-b", title("Second")))
        assertEquals("Second", state.value?.track?.title)
    }

    @Test
    fun sourceReloadAndProfileChangeClearTheSongAndRejectStaleUpdates() {
        val station = station()
        val state = RadioNowPlayingState()
        state.bind(station, "profile-a", "source-a")
        state.accept(station, "profile-a", "source-a", title("First"))
        assertFalse(state.bind(station, "profile-a", "source-a"))
        assertTrue(state.bind(station, "profile-a", "source-b"))
        assertNull(state.value?.track)
        assertFalse(state.accept(station, "profile-a", "source-a", title("Old connection")))
        assertTrue(state.accept(station, "profile-a", "source-b", title("New connection")))
        assertTrue(state.bind(station, "profile-b", "source-b"))
        assertNull(state.value?.track)
        assertFalse(state.accept(station, "profile-a", "source-b", title("Other profile")))
        assertFalse(state.owns(station, "profile-a", "source-b"))
        assertTrue(state.owns(station, "profile-b", "source-b"))
    }

    @Test
    fun repeatedPacketsDoNotRepublishAndNonRadioBindingsClearTheStation() {
        val station = station()
        val state = RadioNowPlayingState()
        state.bind(station, "profile", "source")
        assertTrue(state.accept(station, "profile", "source", title("Song")))
        assertFalse(state.accept(station, "profile", "source", title("Song")))
        assertTrue(state.clearTrack())
        assertFalse(state.clearTrack())
        assertFalse(state.accept(station, "profile", "source", RadioMetadataUpdate(hasArtist = true, artist = "Late artist")))
        val television = PlayQueueItem.liveTv("TV", "https://streams.example/tv.m3u8", null, null, null)
        assertTrue(state.bind(television, "profile", "tv"))
        assertNull(state.value)
        assertFalse(state.accept(station, "profile", "source", title("Late song")))
    }

    private fun title(value: String) = RadioMetadataUpdate(hasTitle = true, title = value)
    private fun station() = PlayQueueItem.radioStation("Station", "https://streams.example/radio", null, false, null)
}
