/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonParser
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.services.youtube.WatchDataCache

class YoutubeLiveChatSessionTest {
    @Test
    fun replayFetchesAtZeroAndDeliversFutureMessagesOnlyAtTheirPlaybackPosition() {
        var requests = 0
        val session = YoutubeLiveChatSession(0, URL, 0) { _, position, live ->
            requests++
            assertEquals(0L, position)
            assertFalse(live)
            replayPage("""${replayMessage("zero", 0)},${replayMessage("later", 1000)}""")
        }
        session.initialize(initial(true))
        session.poll()
        assertEquals(listOf("zero"), session.messages().map { it.commentText })
        session.poll()
        assertEquals(1, requests)
        session.setCurrentPlayPosition(1000)
        assertEquals(listOf("later"), session.messages().map { it.commentText })
        // End-of-replay stops polling, but rewinding can load the earlier comments again.
        session.poll()
        assertEquals(1, requests)
        session.setCurrentPlayPosition(0)
        session.poll()
        assertEquals(2, requests)
        assertEquals(listOf("zero"), session.messages().map { it.commentText })
    }

    @Test
    fun failedPollingIsVisibleToTheConsumerInsteadOfBecomingAnEmptySuccess() {
        var fail = true
        val session = YoutubeLiveChatSession(0, URL, 0) { _, _, _ ->
            if (fail) throw IOException("Fixture network failure")
            json("""{"continuationContents":{"liveChatContinuation":{"continuations":[{"timedContinuationData":{"continuation":"next"}}],"actions":[]}}}""")
        }
        session.initialize(initial(false))
        session.poll()
        val failure = assertThrows(ParsingException::class.java) { session.messages() }
        assertTrue(failure.cause is IOException)
        fail = false
        session.poll()
        assertTrue(session.messages().isEmpty())
    }

    @Test
    fun aSeekDiscardsAnOlderInFlightReplayResponse() {
        lateinit var session: YoutubeLiveChatSession
        var requests = 0
        session = YoutubeLiveChatSession(0, URL, 0) { _, position, _ ->
            requests++
            if (requests == 1) {
                session.setCurrentPlayPosition(30_000)
                replayPage(replayMessage("stale", 0))
            } else {
                assertEquals(30_000L, position)
                replayPage(replayMessage("current", 30_000))
            }
        }
        session.initialize(initial(true))
        session.poll()
        assertTrue(session.messages().isEmpty())
        session.poll()
        assertEquals(listOf("current"), session.messages().map { it.commentText })
    }

    @Test
    fun watchMetadataCacheMissDoesNotPreventChatBootstrap() {
        val session = YoutubeLiveChatSession(0, URL, WatchDataCache())
        session.initialize(initial(true))
        assertFalse(session.isDisabled())
        session.initialize("var ytInitialData = {\"contents\":{\"twoColumnWatchNextResults\":{}}};")
        assertTrue(session.isDisabled())
    }

    private fun initial(replay: Boolean) = """var ytInitialData = {"contents":{"twoColumnWatchNextResults":{"conversationBar":{"liveChatRenderer":{"isReplay":$replay,"continuations":[{"reloadContinuationData":{"continuation":"initial"}}]}}}}};"""
    private fun replayMessage(id: String, offset: Long) = """{"replayChatItemAction":{"videoOffsetTimeMsec":"$offset","actions":[{"addChatItemAction":{"item":{"liveChatTextMessageRenderer":{"id":"$id","authorName":{"simpleText":"Author"},"message":{"runs":[{"text":"$id"}]}}}}}]}}"""
    private fun replayPage(actions: String) = json("""{"continuationContents":{"liveChatContinuation":{"continuations":[],"actions":[$actions]}}}""")
    private fun json(value: String) = JsonParser.`object`().from(value)

    companion object {
        private const val URL = "https://www.youtube.com/watch?v=abcdefghijk"
    }
}
