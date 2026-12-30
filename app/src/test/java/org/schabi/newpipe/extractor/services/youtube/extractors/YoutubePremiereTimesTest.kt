/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class YoutubePremiereTimesTest {
    private fun video(id: String) = StreamInfoItem(0, "https://www.youtube.com/watch?v=$id", "Video", StreamType.VIDEO_STREAM).apply { upcomingStatus = true }

    @Test
    fun fillsOnlyUnknownVideoTimesAndBoundsLookupsAcrossPages() {
        val resolver = YoutubePremiereTimes()
        val cards = listOf("abcdefghijk", "abcdefghijl", "abcdefghijm").map(::video)
        val calls = mutableListOf<String>()
        fun fill(tab: String) = resolver.fillFrom(tab, cards) { id ->
            calls.add(id)
            JsonParser.`object`().from("""{"videoDetails":{"videoId":"$id"},"microformat":{"playerMicroformatRenderer":{"liveBroadcastDetails":{"startTimestamp":"2026-12-31T13:00:00Z"}}}}""")
        }
        fill(ChannelTabs.LIVESTREAMS)
        assertEquals(0, calls.size)
        repeat(2) { fill(ChannelTabs.VIDEOS) }
        assertEquals(2, calls.size)
        assertEquals("2026-12-31T13:00Z", cards.first().uploadDate!!.offsetDateTime().toString())
        assertNull(cards.last().uploadDate)
    }

    @Test
    fun usesExplicitOfflineSlateWithoutInferringFromPublishedDate() {
        val card = video("abcdefghijk")
        YoutubePremiereTimes().fillFrom(ChannelTabs.VIDEOS, listOf(card)) { id ->
            JsonParser.`object`().from(
                """{"videoDetails":{"videoId":"$id"},"playabilityStatus":{"liveStreamability":{"liveStreamabilityRenderer":{"offlineSlate":{"liveStreamOfflineSlateRenderer":{"scheduledStartTime":"1800000000"}}}}}}"""
            )
        }
        assertEquals(1800000000L, card.uploadDate!!.offsetDateTime().toEpochSecond())
    }

    @Test
    fun ignoresOrdinaryUploadsMismatchedResponsesAndFailures() {
        val cards = listOf("abcdefghijk", "abcdefghijl", "abcdefghijm").map(::video)
        cards.first().upcomingStatus = null
        YoutubePremiereTimes().fillFrom(ChannelTabs.VIDEOS, cards) { id ->
            if (id == "abcdefghijk") throw AssertionError("Unexpected ordinary video")
            if (id == "abcdefghijl") throw java.io.IOException()
            JsonParser.`object`().from("""{"videoDetails":{"videoId":"different"},"microformat":{"playerMicroformatRenderer":{"liveBroadcastDetails":{"startTimestamp":"2026-12-31T13:00:00Z"}}}}""")
        }
        cards.forEach { assertNull(it.uploadDate) }
    }
}
