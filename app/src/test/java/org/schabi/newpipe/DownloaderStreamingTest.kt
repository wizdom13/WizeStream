/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe

import java.util.concurrent.TimeUnit
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response as HttpResponse
import okhttp3.ResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.network.ExtractorRedirectOptions

class DownloaderStreamingTest {
    private val url = "https://example.org/plugin-stream"

    @Test
    fun streamingGetDoesNotBufferTheBodyAndClosesItsSource() {
        val body = TrackedBody()
        val redirectedUrl = "https://example.org/podcasts/redirected/feed.xml"
        val downloader: Downloader = DownloaderImpl.init(
            OkHttpClient.Builder().addInterceptor { chain ->
                HttpResponse.Builder().request(chain.request().newBuilder().url(redirectedUrl).build()).protocol(Protocol.HTTP_1_1)
                    .code(503).message("fixture").header("X-Fixture", "stream").body(body).build()
            }
        )
        downloader.getStreaming(url, null, null).use { response ->
            assertEquals(503, response.responseCode())
            assertEquals(redirectedUrl, response.latestUrl())
            assertEquals("stream", response.getHeader("x-fixture"))
            assertNull(response.getHeader("Missing"))
            assertEquals(0, body.reads)
            assertFalse(body.closed)
            assertArrayEquals(body.payload, response.body().readBytes())
            assertTrue(body.reads > 0)
        }
        assertTrue(body.closed)
    }

    @Test
    fun streamingPostPreservesCallerHeadersLocalizationAndNullablePayload() {
        for (payload in listOf(null, byteArrayOf(0, 1, -1))) {
            val downloader = DownloaderImpl.init(
                OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request()
                    assertEquals("POST", request.method)
                    assertEquals("Plugin fixture", request.header("User-Agent"))
                    assertEquals("session=profile-local", request.header("Cookie"))
                    assertEquals("fr-FR, fr;q=0.9", request.header("Accept-Language"))
                    assertEquals(listOf("one", "two"), request.headers.values("X-Multi"))
                    val sent = Buffer()
                    request.body!!.writeTo(sent)
                    assertArrayEquals(payload ?: byteArrayOf(), sent.readByteArray())
                    HttpResponse.Builder().request(request).protocol(Protocol.HTTP_1_1)
                        .code(200).message("fixture").body(TrackedBody()).build()
                }
            )
            val headers = mapOf(
                "User-Agent" to listOf("Plugin fixture"),
                "Cookie" to listOf("session=profile-local"),
                "X-Multi" to listOf("one", "two")
            )
            downloader.postStreaming(url, headers, payload, Localization("fr", "FR")).use {
                assertEquals(200, it.responseCode())
            }
        }
    }

    @Test
    fun youtubeAntiBotErrorsCloseTheUnconsumedBody() {
        val body = TrackedBody()
        val challengeUrl = "https://www.youtube.com/watch?v=BaW_jenozKc"
        val downloader = DownloaderImpl.init(
            OkHttpClient.Builder().addInterceptor { chain ->
                HttpResponse.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(429).message("fixture").body(body).build()
            }
        )
        val error = assertThrows(ReCaptchaException::class.java) {
            downloader.getStreaming(challengeUrl, null, null)
        }
        assertEquals(challengeUrl, error.url)
        assertEquals(0, body.reads)
        assertTrue(body.closed)
    }

    @Test
    fun nonYoutubeRateLimitsKeepTheBodyOpenUntilTheCallerClosesIt() {
        val body = TrackedBody()
        val downloader = DownloaderImpl.init(
            OkHttpClient.Builder().addInterceptor { chain ->
                HttpResponse.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(429).message("fixture").body(body).build()
            }
        )
        downloader.getStreaming(url, null, null).use { response ->
            assertEquals(429, response.responseCode())
            assertEquals(0, body.reads)
            assertFalse(body.closed)
        }
        assertTrue(body.closed)
    }

    @Test
    fun callerDeadlineDoesNotChangeTheDefaultClientTimeouts() {
        val downloader = DownloaderImpl.init(
            OkHttpClient.Builder()
                .connectTimeout(7, TimeUnit.SECONDS)
                .callTimeout(8, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    assertEquals(2500, chain.connectTimeoutMillis())
                    assertEquals(2500, chain.readTimeoutMillis())
                    assertEquals(TimeUnit.MILLISECONDS.toNanos(2500), chain.call().timeout().timeoutNanos())
                    HttpResponse.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(200).message("fixture").body(TrackedBody()).build()
                }
        )
        downloader.getStreaming(url, null, null, 2500).close()
        assertEquals(7000, downloader.client.connectTimeoutMillis)
        assertEquals(30000, downloader.client.readTimeoutMillis)
        assertEquals(8000, downloader.client.callTimeoutMillis)
    }

    @Test
    fun existingDownloaderSubclassesReceiveBinarySafeStreamingFallbacks() {
        val payload = byteArrayOf(0, -1, 0x42)
        val requests = mutableListOf<Request>()
        val downloader = object : Downloader() {
            override fun execute(request: Request): Response {
                requests += request
                return Response(206, "fixture", null, "not the binary payload", payload, url)
            }

            override fun executeAsync(request: Request, callback: AsyncCallback) = throw UnsupportedOperationException("Synchronous fixture")
        }
        downloader.getStreaming(url, null, null, 500).use {
            assertEquals(206, it.responseCode())
            assertEquals(url, it.latestUrl())
            assertArrayEquals(payload, it.body().readBytes())
        }
        downloader.postStreaming(url, null, payload, null).use {
            assertEquals(url, it.latestUrl())
            assertArrayEquals(payload, it.body().readBytes())
        }
        assertEquals(listOf("GET", "POST"), requests.map { it.httpMethod() })
        assertArrayEquals(payload, requests.last().dataToSend())
    }

    @Test
    fun requestStreamingForwardsEveryOptionAndItsDeadlineWithoutBuffering() {
        val body = TrackedBody()
        val downloader = DownloaderImpl.init(
            OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).addInterceptor { chain ->
                val request = chain.request()
                assertEquals("POST", request.method)
                assertEquals("Search fixture", request.header("User-Agent"))
                assertEquals(listOf("one", "two"), request.headers.values("X-Multi"))
                assertNull(request.header("Accept-Language"))
                assertFalse(request.tag(ExtractorRedirectOptions::class.java)!!.followRedirects)
                val sent = Buffer()
                request.body!!.writeTo(sent)
                assertArrayEquals(byteArrayOf(0, -1, 42), sent.readByteArray())
                assertEquals(2500, chain.connectTimeoutMillis())
                assertEquals(2500, chain.readTimeoutMillis())
                assertEquals(TimeUnit.MILLISECONDS.toNanos(2500), chain.call().timeout().timeoutNanos())
                HttpResponse.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture").body(body).build()
            }
        )
        val request = Request.newBuilder().post(url, byteArrayOf(0, -1, 42)).followRedirects(false)
            .localization(Localization("fr", "FR")).automaticLocalizationHeader(false)
            .headers(mapOf("User-Agent" to listOf("Search fixture"), "X-Multi" to listOf("one", "two"))).build()
        downloader.getStreaming(request, 2500).use { response ->
            assertEquals(0, body.reads)
            assertArrayEquals(body.payload, response.body().readBytes())
        }
        assertTrue(body.closed)
        assertEquals(8000, downloader.client.callTimeoutMillis)
        assertTrue(downloader.client.followRedirects)
    }

    @Test
    fun requestStreamingDefaultPreservesLegacyDownloaderCompatibilityAndRequestIdentity() {
        val request = Request.newBuilder().get(url).followRedirects(false)
            .localization(Localization("fr", "FR")).automaticLocalizationHeader(false)
            .headers(mapOf("User-Agent" to listOf("Search fixture"))).build()
        val payload = byteArrayOf(0, -1, 42)
        val legacy = object : Downloader() {
            override fun execute(input: Request): Response {
                assertSame(request, input)
                assertFalse(input.followRedirects())
                assertEquals("fr", input.localization()!!.languageCode)
                assertEquals(setOf("User-Agent"), input.headers().keys)
                return Response(200, "fixture", mapOf("X-Fixture" to listOf("legacy")), "not raw bytes", payload, url)
            }

            override fun executeAsync(request: Request, callback: AsyncCallback) = throw UnsupportedOperationException("Synchronous fixture")
        }
        legacy.getStreaming(request, 2500).use {
            assertEquals(url, it.latestUrl())
            assertEquals("legacy", it.getHeader("X-Fixture"))
            assertArrayEquals(payload, it.body().readBytes())
        }
    }

    private class TrackedBody : ResponseBody() {
        val payload = byteArrayOf(0, 1, -1, 42)
        var reads = 0
        var closed = false
        private val bytes = Buffer().write(payload)
        private val stream = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                reads++
                return bytes.read(sink, byteCount)
            }

            override fun timeout() = Timeout.NONE

            override fun close() {
                closed = true
            }
        }.buffer()

        override fun contentType(): MediaType? = null
        override fun contentLength() = payload.size.toLong()
        override fun source() = stream
    }
}
