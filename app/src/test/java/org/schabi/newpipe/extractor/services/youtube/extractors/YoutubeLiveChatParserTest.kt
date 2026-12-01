/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.stream.StreamType

class YoutubeLiveChatParserTest {
    @Test
    fun archivedLiveMetadataOffersReplayWithoutChangingFinitePlaybackOrAssumingAvailability() {
        val archive = json("""{"videoDetails":{"isLiveContent":true,"isLive":false}}""")
        assertTrue(YoutubeLiveChatParser.isReplayCandidate(archive, null))
        assertEquals(StreamType.VIDEO_STREAM, YoutubeStreamKind.resolve(archive, false))
        assertFalse(YoutubeLiveChatParser.isReplayCandidate(json("""{"videoDetails":{"isLiveContent":false}}"""), null))
        assertFalse(YoutubeLiveChatParser.isReplayCandidate(null, null))
        assertNull(YoutubeLiveChatParser.initial("var ytInitialData = {\"contents\":{\"twoColumnWatchNextResults\":{}}};").continuation)
    }

    @Test
    fun initialMetadataAcceptsAssignmentVariantsAndIgnoresJsonBracesInsideText() {
        val data = """{"contents":{"twoColumnWatchNextResults":{"conversationBar":{"liveChatRenderer":{"isReplay":true,"continuations":[{"reloadContinuationData":{"continuation":"initial"}}]}}}},"text":"Brace }; and \"quoted\" text"}"""
        for (assignment in listOf("var ytInitialData = ", "window[\"ytInitialData\"] = ", "window['ytInitialData']=", "ytInitialData=")) {
            val initial = YoutubeLiveChatParser.initial("<script>$assignment$data;</script>")
            assertEquals("initial", initial.continuation)
            assertFalse(initial.live)
        }
        assertTrue(YoutubeLiveChatParser.isReplayCandidate(null, json(data)))
    }

    @Test
    fun malformedMetadataAndMissingContinuationAreErrorsInsteadOfUnavailableChat() {
        for (html in listOf(
            "<html>Consent or access page</html>",
            "var ytInitialData = {};",
            "var ytInitialData = {\"contents\":{\"twoColumnWatchNextResults\":{\"conversationBar\":{\"liveChatRenderer\":{}}}}};"
        )) {
            assertThrows(ParsingException::class.java) { YoutubeLiveChatParser.initial(html) }
        }
    }

    @Test
    fun replayContinuationsAreFoundByTypeRegardlessOfTheirOrder() {
        val both = page("""[{"playerSeekContinuationData":{"continuation":"seek"}},{"liveChatReplayContinuationData":{"continuation":"next"}}]""")
        assertEquals("seek", YoutubeLiveChatParser.page(both, false).continuation)
        assertEquals("seek", YoutubeLiveChatParser.page(both, false).seekContinuation)
        assertEquals("next", YoutubeLiveChatParser.page(page("""[{"liveChatReplayContinuationData":{"continuation":"next"}}]"""), false).continuation)
        for (kind in listOf("timedContinuationData", "invalidationContinuationData")) {
            assertEquals("live", YoutubeLiveChatParser.page(page("""[{"$kind":{"continuation":"live"}}]"""), true).continuation)
        }
    }

    @Test
    fun replayEndIsDistinctFromAnUnknownOrMissingLiveContinuation() {
        assertNull(YoutubeLiveChatParser.page(page("[]"), false).continuation)
        assertThrows(ParsingException::class.java) { YoutubeLiveChatParser.page(page("[]"), true) }
        assertThrows(ParsingException::class.java) { YoutubeLiveChatParser.page(page("""[{"futureUnknownData":{}}]"""), false) }
        assertThrows(ParsingException::class.java) { YoutubeLiveChatParser.page(json("{}"), false) }
    }

    @Test
    fun everyReplayActionAndPaidMessageRetainsItsOffset() {
        val response = json("""{"continuationContents":{"liveChatContinuation":{"continuations":[],"actions":[{"replayChatItemAction":{"videoOffsetTimeMsec":"1250","actions":[{"addChatItemAction":{"item":{"liveChatTextMessageRenderer":{"id":"one"}}}},{"addChatItemAction":{"item":{"liveChatPaidMessageRenderer":{"id":"two"}}}}]}}]}}}""")
        val messages = YoutubeLiveChatParser.page(response, false).messages
        assertEquals(listOf("one", "two"), messages.map { it.data.getString("id") })
        assertEquals(listOf(1250L, 1250L), messages.map { it.offsetMillis })
        assertEquals(listOf(false, true), messages.map { it.paid })
    }

    private fun page(continuations: String) = json("""{"continuationContents":{"liveChatContinuation":{"continuations":$continuations,"actions":[]}}}""")
    private fun json(value: String) = JsonParser.`object`().from(value)
}
