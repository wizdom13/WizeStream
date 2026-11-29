/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class RadioPlaybackQueueTest {
    @Test
    fun directoryMetadataSurvivesSavedStationsAndTheSelectedQueueItem() {
        val station = RadioDirectory.parse(
            """[{"name":"Radio One","url":"https://radio.example/live.m3u8","stationuuid":"original-station-id",
                "country":"Lebanon","language":"arabic","tags":"news,talk","homepage":"https://radio.example/",
                "codec":"AAC","bitrate":128,"favicon":"https://radio.example/logo.png"}]"""
        ).single()
        val restored = requireNotNull(RadioStation.fromJson(station.json()))
        assertEquals(station, restored)
        val item = restored.queueItem("profile-a")
        val descriptor = requireNotNull(item.directStreamDescriptor)
        assertEquals("profile-a", descriptor.profileId)
        assertEquals(DirectStreamDescriptor.Source.RADIO_BROWSER, descriptor.source)
        assertEquals("original-station-id", descriptor.channelId)
        assertEquals("Lebanon", descriptor.country)
        assertEquals("arabic", descriptor.language)
        assertEquals("news,talk", descriptor.genres)
        assertEquals("https://radio.example/", descriptor.websiteUrl)
        assertEquals("AAC", descriptor.codec)
        assertEquals(128, descriptor.bitrateKbps)
        assertEquals("application/x-mpegURL", item.mimeType)
        item.stream.test().assertError(IllegalStateException::class.java)
    }

    @Test
    fun previousAndNextFollowTheVisibleSnapshotWithoutDependingOnLaterSearchResults() {
        val visible = (1..3).map { RadioStation("Station $it", "https://radio.example/$it") }.toMutableList()
        val selected = visible[1]
        val queue = requireNotNull(RadioPlaybackQueue.create(visible, selected, "profile-a"))
        visible.clear()

        assertEquals(1, queue.index)
        assertEquals(3, queue.size())
        assertEquals(selected.url, queue.item!!.url)
        assertEquals("Station 1", queue.getItem(0)!!.title)
        assertEquals("Station 3", queue.getItem(2)!!.title)
        assertTrue(queue.streams.all { it.directStreamDescriptor!!.profileId == "profile-a" })
        assertNull(RadioPlaybackQueue.create(visible, selected, "profile-a"))
    }

    @Test
    fun legacySavedStationsDoNotInventADirectoryIdentity() {
        val station = RadioStation.fromJson(org.json.JSONObject("""{"name":"Old station","url":"https://radio.example/live"}"""))!!
        val descriptor = station.queueItem("profile-a").directStreamDescriptor!!
        assertEquals(DirectStreamDescriptor.Source.UNKNOWN, descriptor.source)
        assertEquals("", descriptor.channelId)
        assertEquals("", descriptor.sourceName)
    }
}
