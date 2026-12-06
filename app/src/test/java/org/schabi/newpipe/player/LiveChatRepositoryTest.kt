package org.schabi.newpipe.player

import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.bulletComments.BulletCommentsExtractor
import org.schabi.newpipe.extractor.bulletComments.BulletCommentsInfoItem
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType

class LiveChatRepositoryTest {
    @Test
    fun liveAndUpcomingYouTubeVideosExposeChatTabButOrdinaryVideosDoNot() {
        fun info(
            type: StreamType,
            upcoming: Boolean = false,
            service: Int = ServiceList.YouTube.serviceId
        ): StreamInfo {
            return StreamInfo(service, "test", "https://example.com/video", "Video").apply {
                streamType = type
                isUpcoming = upcoming
            }
        }

        assertTrue(LiveChatRepository.supports(info(StreamType.LIVE_STREAM)))
        assertTrue(LiveChatRepository.supports(info(StreamType.AUDIO_LIVE_STREAM)))
        assertTrue(LiveChatRepository.supports(info(StreamType.POST_LIVE_STREAM)))
        assertTrue(LiveChatRepository.supports(info(StreamType.VIDEO_STREAM, upcoming = true)))
        assertFalse(LiveChatRepository.supports(info(StreamType.VIDEO_STREAM)))
        assertFalse(LiveChatRepository.supports(info(StreamType.LIVE_STREAM, service = 99)))

        val archived = info(StreamType.VIDEO_STREAM).apply { isChatReplayCandidate = true }
        assertTrue(LiveChatRepository.supports(archived))
        assertEquals(StreamType.VIDEO_STREAM, archived.streamType)
        archived.isSupportBulletComments = false
        assertFalse(LiveChatRepository.supports(archived))
    }

    @Test
    fun cancellingCollectionDisconnectsExtractor() = runBlocking {
        val extractor = mock(BulletCommentsExtractor::class.java)
        `when`(extractor.liveMessages).thenReturn(emptyList())
        assertTrue(LiveChatRepository.observe { extractor }.first().isSuccess)
        verify(extractor).disconnect()
    }

    @Test
    fun disabledChatReportsFailureAndDisconnects() = runBlocking {
        val extractor = mock(BulletCommentsExtractor::class.java)
        `when`(extractor.isDisabled).thenReturn(true)
        val result = LiveChatRepository.observe { extractor }.first()
        assertTrue(result.exceptionOrNull() is LiveChatUnavailableException)
        verify(extractor).disconnect()
    }

    @Test
    fun transientLiveChatConnectionFailureRetriesWhileVisible() = runBlocking {
        val recovered = mock(BulletCommentsExtractor::class.java)
        `when`(recovered.liveMessages).thenReturn(emptyList())
        var attempts = 0
        val results = LiveChatRepository.observe(retryDelayMillis = 0L) {
            if (++attempts == 1) throw IOException("Temporary connection interruption")
            recovered
        }.take(2).toList()

        assertTrue(results.first().isFailure)
        assertTrue(results.last().isSuccess)
        assertTrue(attempts == 2)
        verify(recovered).disconnect()
    }

    @Test
    fun persistentLiveChatErrorsStopAfterBoundedRetries() = runBlocking {
        var attempts = 0
        val results = LiveChatRepository.observe(retryDelayMillis = 0L) {
            attempts++
            throw IOException("Unavailable")
        }.toList()
        assertTrue(results.all { it.isFailure })
        assertTrue(attempts == 4)
    }

    @Test
    fun replayChatReceivesCurrentPlaybackPosition() = runBlocking {
        val extractor = mock(BulletCommentsExtractor::class.java)
        `when`(extractor.liveMessages).thenReturn(emptyList())

        assertTrue(LiveChatRepository.observe({ 42_000L }) { extractor }.first().isSuccess)

        inOrder(extractor).apply {
            verify(extractor).fetchPage()
            verify(extractor).setCurrentPlayPosition(42_000L)
            verify(extractor).initialPage
        }
        verify(extractor).disconnect()
    }

    @Test
    fun pollingFailuresAlsoReachTheUiAndUseBoundedRetries() = runBlocking {
        val opened = mutableListOf<BulletCommentsExtractor>()
        val results = LiveChatRepository.observe(retryDelayMillis = 0L) {
            mock(BulletCommentsExtractor::class.java).also {
                `when`(it.liveMessages).thenThrow(ParsingException("Fixture continuation failure"))
                opened += it
            }
        }.toList()
        assertEquals(4, results.size)
        assertTrue(results.all { it.exceptionOrNull() is ParsingException })
        opened.forEach { verify(it).disconnect() }
    }

    @Test
    fun recoveredChatRegainsRetryBudgetOnlyAfterSustainedPolling() = runBlocking {
        var attempts = 0
        val opened = mutableListOf<BulletCommentsExtractor>()
        val results = LiveChatRepository.observe(retryDelayMillis = 0L, pollDelayMillis = 0L) {
            attempts++
            if (attempts <= 3 || attempts in 5..6) throw IOException("Temporary connection failure")
            mock(BulletCommentsExtractor::class.java).also { extractor ->
                var polls = 0
                doAnswer {
                    if (++polls > 10) throw ParsingException("Later continuation failure")
                    emptyList<BulletCommentsInfoItem>()
                }.`when`(extractor).liveMessages
                opened += extractor
            }
        }.take(17).toList()

        assertEquals(7, attempts)
        assertEquals(6, results.count { it.isFailure })
        assertEquals(11, results.count { it.isSuccess })
        opened.forEach { verify(it).disconnect() }
    }

    @Test
    fun briefStartupSuccessDoesNotResetPersistentFailureBudget() = runBlocking {
        var attempts = 0
        val results = LiveChatRepository.observe(retryDelayMillis = 0L, pollDelayMillis = 0L) {
            attempts++
            mock(BulletCommentsExtractor::class.java).also {
                `when`(it.liveMessages).thenReturn(emptyList()).thenThrow(ParsingException("Polling failed"))
            }
        }.toList()

        assertEquals(4, attempts)
        assertEquals(4, results.count { it.isFailure })
        assertEquals(4, results.count { it.isSuccess })
    }

    @Test
    fun downstreamFailureDoesNotStartAnotherConnection() = runBlocking {
        val extractor = mock(BulletCommentsExtractor::class.java)
        `when`(extractor.liveMessages).thenReturn(emptyList())
        val expected = IllegalStateException("Collector retired")
        var attempts = 0
        val error = try {
            LiveChatRepository.observe(retryDelayMillis = 0L) {
                attempts++
                extractor
            }.collect { throw expected }
            null
        } catch (failure: IllegalStateException) {
            failure
        }
        assertSame(expected, error)
        assertEquals(1, attempts)
        verify(extractor).disconnect()
    }

    @Test
    fun replayChatPositionSourceCanSuspendWithoutBlockingExtraction() = runBlocking {
        val extractor = mock(BulletCommentsExtractor::class.java)
        `when`(extractor.liveMessages).thenReturn(emptyList())

        val result = LiveChatRepository.observe(
            positionProvider = {
                delay(1)
                3_500L
            },
            factory = { extractor }
        ).first()
        assertTrue(result.isSuccess)

        verify(extractor).setCurrentPlayPosition(3_500L)
        verify(extractor).disconnect()
    }
}
