/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.extractor.services.youtube

import com.grack.nanojson.JsonParser
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import okhttp3.Call
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

class YoutubeLiveManifestDeadlineTest {
    private val previousDownloader = NewPipe.getDownloader()
    private val previousLocalization = NewPipe.getPreferredLocalization()
    private val previousCountry = NewPipe.getPreferredContentCountry()

    @After
    fun tearDown() {
        Thread.interrupted()
        NewPipe.init(previousDownloader, previousLocalization, previousCountry)
    }

    @Test
    fun optionalDiscoveryDoesNotChangeAuthenticatedOrArchivedPlayback() {
        val live = JsonParser.`object`().from(
            """{"playabilityStatus":{"liveStreamability":{}},"videoDetails":{},"streamingData":{"hlsManifestUrl":"https://example.test/live.m3u8"}}"""
        )
        assertTrue(YoutubeLiveManifestDiscovery.needsRequest(live, listOf(live.getObject("streamingData")), false))
        assertFalse(YoutubeLiveManifestDiscovery.needsRequest(live, listOf(live.getObject("streamingData")), true))
        live.getObject("videoDetails")["isPostLiveDvr"] = true
        assertFalse(YoutubeLiveManifestDiscovery.needsRequest(live, listOf(live.getObject("streamingData")), false))
    }

    @Test
    fun stalledVisitorRequestIsCancelledAndLateReplyCannotStartPlayerRequest() {
        val transport = mock(Call::class.java)
        lateinit var pending: Downloader.AsyncCallback
        var requestCount = 0
        var clock = 0L
        NewPipe.init(object : Downloader() {
            override fun execute(request: Request): Response = throw AssertionError("Synchronous request")
            override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall {
                requestCount++
                pending = callback
                clock = TimeUnit.MILLISECONDS.toNanos(1)
                return CancellableCall(transport)
            }
        })
        assertThrows(SocketTimeoutException::class.java) {
            YoutubeLiveManifestDiscovery.fetch(Localization.DEFAULT, ContentCountry.DEFAULT, VIDEO, "nonce", timeoutMs = 1) { clock }
        }
        verify(transport).cancel()
        pending.onSuccess(visitorResponse())
        assertEquals(1, requestCount)
    }

    @Test
    fun visitorAndPlayerShareOneDeadline() {
        var clock = 0L
        val waits = mutableListOf<Long>()
        val playerTransport = mock(Call::class.java)
        var requestCount = 0
        NewPipe.init(object : Downloader() {
            override fun execute(request: Request): Response = throw AssertionError("Synchronous request")
            override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall {
                requestCount++
                val visitor = requestCount == 1
                if (visitor) {
                    clock = TimeUnit.MILLISECONDS.toNanos(3_000)
                    callback.onSuccess(visitorResponse())
                }
                return object : CancellableCall(if (visitor) mock(Call::class.java) else playerTransport) {
                    override fun await(timeout: Long, unit: TimeUnit): Boolean {
                        waits += unit.toMillis(timeout)
                        return visitor
                    }
                }
            }
        })
        assertThrows(SocketTimeoutException::class.java) {
            YoutubeLiveManifestDiscovery.fetch(Localization.DEFAULT, ContentCountry.DEFAULT, VIDEO, "nonce", 4_000) { clock }
        }
        assertEquals(2, requestCount)
        assertEquals(listOf(1_000L, 1_000L), waits)
        verify(playerTransport).cancel()
    }

    @Test
    fun interruptedWaitCancelsTransportAndPreservesInterruption() {
        val transport = mock(Call::class.java)
        NewPipe.init(object : Downloader() {
            override fun execute(request: Request): Response = throw AssertionError("Synchronous request")
            override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall = object : CancellableCall(transport) {
                override fun await(timeout: Long, unit: TimeUnit): Boolean = throw InterruptedException("fixture cancellation")
            }
        })
        assertThrows(InterruptedIOException::class.java) {
            YoutubeLiveManifestDiscovery.fetch(Localization.DEFAULT, ContentCountry.DEFAULT, VIDEO, "nonce")
        }
        assertTrue(Thread.currentThread().isInterrupted)
        verify(transport).cancel()
    }

    private fun visitorResponse(): Response {
        val body = """{"responseContext":{"visitorData":"fixture-visitor-data"}}"""
        return Response(200, "fixture", mapOf("Content-Type" to listOf("application/json")), body, body.encodeToByteArray(), "https://www.youtube.com/youtubei/v1/visitor_id")
    }

    private companion object {
        const val VIDEO = "LWQUdKwde74"
    }
}
