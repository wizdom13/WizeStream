/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import android.app.Application
import android.content.Intent
import android.os.Parcel
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.local.radio.RadioPlaybackQueue
import org.schabi.newpipe.local.radio.RadioStation
import org.schabi.newpipe.util.DirectMediaNavigation
import org.schabi.newpipe.util.KEY_SERVICE_ID
import org.schabi.newpipe.util.KEY_TITLE
import org.schabi.newpipe.util.KEY_URL

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
class DirectStreamRestorationTest {
    @Test
    fun queueItemsSavedBeforeSourceDescriptorsStillRestoreWithTheirOriginalMetadata() {
        // Generated with the unmodified PlayQueueItem from pipe 32809ba208b5.
        val encoded = requireNotNull(javaClass.getResourceAsStream("/direct-stream/legacy-radio-item.base64"))
            .bufferedReader().use { it.readText().trim() }
        val restored = ObjectInputStream(ByteArrayInputStream(Base64.getDecoder().decode(encoded))).use { it.readObject() as PlayQueueItem }
        assertEquals("Legacy radio", restored.title)
        assertEquals("https://radio.example/live", restored.url)
        assertEquals("Lebanon · Arabic", restored.uploader)
        assertEquals(PlayQueueItem.SourceType.RADIO, restored.sourceType)
        assertEquals("application/x-mpegURL", restored.mimeType)
        assertEquals("https://radio.example/logo.png", restored.localThumbnailUrl)
        assertNull(restored.directStreamDescriptor)
    }

    @Test
    fun serializedQueuePreservesVisibleNavigationSelectionAndProfileMetadata() {
        val stations = (1..3).map {
            RadioStation("Station $it", "https://radio.example/$it", stationId = "station-$it", source = DirectStreamDescriptor.Source.RADIO_BROWSER)
        }
        val original = RadioPlaybackQueue.create(stations, stations[1], "owning-profile")!!
        val bytes = ByteArrayOutputStream().also { output -> ObjectOutputStream(output).use { it.writeObject(original) } }.toByteArray()
        val restored = ObjectInputStream(ByteArrayInputStream(bytes)).use { it.readObject() as LocalMediaPlayQueue }

        assertNotSame(original.item, restored.item)
        assertEquals(1, restored.index)
        assertEquals(original.streams.map { it.url }, restored.streams.map { it.url })
        assertEquals(original.streams.map { it.directStreamDescriptor }, restored.streams.map { it.directStreamDescriptor })
        assertEquals("owning-profile", restored.item!!.directStreamDescriptor!!.profileId)
    }

    @Test
    fun aDetailIntentKeepsTheOriginalIdAndSourceAfterItsQueueCacheExpires() {
        val item = PlayQueueItem.liveTv("TV", "https://tv.example/live", "News", "application/x-mpegURL", "https://tv.example/logo.png").apply {
            directStreamDescriptor = DirectStreamDescriptor(
                "owning-profile",
                DirectStreamDescriptor.Source.IPTV_ORG,
                "IPTV-org",
                "https://iptv-org.github.io/iptv/countries/lb.m3u",
                "Channel.lb@HD",
                "LB",
                favoriteUrls = listOf(url, "https://tv.example/alternative")
            )
        }
        val intent = Intent().putExtra(KEY_SERVICE_ID, item.serviceId).putExtra(KEY_URL, item.url).putExtra(KEY_TITLE, item.title)
        DirectMediaNavigation.saveToIntent(intent, LocalMediaPlayQueue(listOf(item), 0))
        val parcel = Parcel.obtain()
        try {
            intent.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            val restoredIntent = Intent.CREATOR.createFromParcel(parcel)
            val restored = DirectMediaNavigation.restoreFromIntent(restoredIntent, null)!!.item!!
            assertEquals(item.directStreamDescriptor, restored.directStreamDescriptor)
            assertEquals(item.localThumbnailUrl, restored.localThumbnailUrl)
            restoredIntent.putExtra(KEY_URL, "https://different.example/live")
            assertNull(DirectMediaNavigation.restoreFromIntent(restoredIntent, null))
        } finally {
            parcel.recycle()
        }
    }
}
