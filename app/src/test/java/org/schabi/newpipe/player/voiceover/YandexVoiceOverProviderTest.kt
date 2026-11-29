/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.voiceover

import com.google.protobuf.CodedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.ProxySelector
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock

class YandexVoiceOverProviderTest {
    @Test
    fun completeFlowSignsCanonicalRequestsAndWaitsForFullAudio() = runBlocking {
        Harness(
            listOf(
                reply("session_response"),
                reply("waiting_response"),
                reply("long_waiting_response"),
                reply("partial_response"),
                reply("finished_response")
            )
        ).use { harness ->
            val progress = mutableListOf<VoiceOverProgress>()
            assertEquals(
                VoiceOverResult.Success(YandexVoiceOverFixtures.string("audio_url")),
                harness.provider.translate(YandexVoiceOverFixtures.request, progress::add)
            )
            assertEquals(listOf(12_000L, 30_000L, 8_000L), harness.delays)
            assertEquals(
                listOf(
                    VoiceOverProgress(VoiceOverProgress.Phase.STARTING),
                    VoiceOverProgress(VoiceOverProgress.Phase.TRANSLATING, 12),
                    VoiceOverProgress(VoiceOverProgress.Phase.QUEUED, 120),
                    VoiceOverProgress(VoiceOverProgress.Phase.TRANSLATING, 8)
                ),
                progress
            )
            assertEquals(5, harness.requests.size)
            val session = harness.requests.first()
            assertEquals("/session/create", session.url.encodedPath)
            assertArrayEquals(YandexVoiceOverFixtures.bytes("session_request"), body(session))
            assertEquals(YandexVoiceOverFixtures.string("session_signature"), session.header("Vtrans-Signature"))
            assertNull(session.header("Sec-Vtrans-Sk"))
            harness.requests.drop(1).forEachIndexed { index, request ->
                assertEquals("/video-translation/translate", request.url.encodedPath)
                assertArrayEquals(YandexVoiceOverFixtures.bytes(if (index == 0) "manual_first_request" else "poll_request"), body(request))
                assertEquals(
                    YandexVoiceOverFixtures.string(if (index == 0) "manual_first_signature" else "poll_signature"),
                    request.header("Vtrans-Signature")
                )
                assertEquals("fixture-session-key", request.header("Sec-Vtrans-Sk"))
                assertEquals(YandexVoiceOverFixtures.string("token"), request.header("Sec-Vtrans-Token"))
            }
            harness.requests.forEach { request ->
                assertEquals("POST", request.method)
                assertEquals("api.browser.yandex.ru", request.url.host)
                assertTrue(request.url.isHttps)
                assertEquals("application/x-protobuf", request.header("Content-Type"))
                assertNull(request.header("Cookie"))
                assertNull(request.header("Authorization"))
                assertNull(request.header("Proxy-Authorization"))
            }
        }
    }

    @Test
    fun everyTerminalProtocolStateStopsWithoutAudioUploadOrAuthentication() = runBlocking {
        val states = listOf(
            "audio_requested_response" to VoiceOverResult.NeedsAudioUpload,
            "login_required_response" to VoiceOverResult.NeedsLogin,
            "failed_response" to VoiceOverResult.Failure("translation_failed", retryable = true),
            "unknown_status_response" to VoiceOverResult.Failure("protocol_error")
        )
        states.forEach { (fixture, expected) ->
            Harness(listOf(reply("session_response"), reply(fixture))).use { harness ->
                assertEquals(expected, harness.provider.translate(YandexVoiceOverFixtures.request))
                assertEquals(listOf("/session/create", "/video-translation/translate"), harness.requests.map { it.url.encodedPath })
                assertTrue(harness.delays.isEmpty())
            }
        }
    }

    @Test
    fun invalidInputNeverCreatesASessionOrNotifiesProgress() = runBlocking {
        val valid = YandexVoiceOverFixtures.request
        val invalid = listOf(
            valid.copy(videoId = "https://youtu.be/LK6nLR1bzpI") to "invalid_video_id",
            valid.copy(videoId = "../private/") to "invalid_video_id",
            valid.copy(videoId = "LK6nLR1bzpI\n") to "invalid_video_id",
            valid.copy(durationSeconds = 0) to "invalid_duration",
            valid.copy(durationSeconds = -1) to "invalid_duration",
            valid.copy(durationSeconds = 14_401) to "invalid_duration",
            valid.copy(durationSeconds = Long.MAX_VALUE) to "invalid_duration",
            valid.copy(sourceLanguage = "xx") to "unsupported_source_language",
            valid.copy(targetLanguage = "auto") to "unsupported_target_language",
            valid.copy(targetLanguage = "fr") to "unsupported_target_language"
        )
        Harness(emptyList()).use { harness ->
            invalid.forEach { (request, reason) ->
                assertEquals(VoiceOverResult.Unsupported(reason), harness.provider.translate(request) { error("Invalid request emitted progress") })
            }
            assertTrue(harness.requests.isEmpty())
        }
    }

    @Test
    fun supportedLanguagesAndDurationEndpointsAreAccepted() = runBlocking {
        VoiceOverLanguages.targetLanguages.forEach { target ->
            listOf(1L, YandexVoiceOverProvider.MAX_DURATION_SECONDS).forEach { duration ->
                Harness(listOf(reply("session_response"), reply("finished_response"))).use { harness ->
                    assertTrue(
                        harness.provider.translate(
                            YandexVoiceOverFixtures.request.copy(sourceLanguage = "auto", targetLanguage = target, durationSeconds = duration)
                        ) is VoiceOverResult.Success
                    )
                }
            }
        }
    }

    @Test
    fun etaCannotBusyPollAndTheWholeTranslationHasABoundedDeadline() = runBlocking {
        Harness(
            listOf(reply("session_response"), Reply(translation(2, -1)), Reply(translation(2, 0)), Reply(translation(3, 100_000))),
            timeoutMillis = 20_000
        ).use { harness ->
            assertEquals(VoiceOverResult.Failure("timeout", retryable = true), harness.provider.translate(YandexVoiceOverFixtures.request))
            assertEquals(listOf(10_000L, 5_000L, 5_000L), harness.delays)
            assertEquals(4, harness.requests.size)
        }
    }

    @Test
    fun expiredAnonymousSessionsAreReplacedWithoutReusingAccountState() = runBlocking {
        Harness(
            listOf(
                Reply(session("short-session", 1)),
                reply("waiting_response"),
                Reply(session("replacement-session", 3600)),
                reply("finished_response")
            )
        ).use { harness ->
            assertTrue(harness.provider.translate(YandexVoiceOverFixtures.request) is VoiceOverResult.Success)
            assertEquals(
                listOf("/session/create", "/video-translation/translate", "/session/create", "/video-translation/translate"),
                harness.requests.map { it.url.encodedPath }
            )
            assertEquals("short-session", harness.requests[1].header("Sec-Vtrans-Sk"))
            assertEquals("replacement-session", harness.requests[3].header("Sec-Vtrans-Sk"))
            assertArrayEquals(YandexVoiceOverFixtures.bytes("poll_request"), body(harness.requests[3]))
        }
    }

    @Test
    fun unusablyShortSessionsCannotCauseAnUnlimitedCreationLoop() = runBlocking {
        val responses = List(3) { listOf(Reply(session("short-session", 1)), reply("waiting_response")) }.flatten()
        Harness(responses).use { harness ->
            assertEquals(VoiceOverResult.Failure("session_expired", retryable = true), harness.provider.translate(YandexVoiceOverFixtures.request))
            assertEquals(6, harness.requests.size)
        }
    }

    @Test
    fun eachExplicitTranslationGetsItsOwnEphemeralSession() = runBlocking {
        Harness(
            listOf(
                Reply(session("first-session", 3600)),
                reply("finished_response"),
                Reply(session("second-session", 3600)),
                reply("finished_response")
            )
        ).use { harness ->
            repeat(2) { assertTrue(harness.provider.translate(YandexVoiceOverFixtures.request) is VoiceOverResult.Success) }
            assertEquals(2, harness.requests.count { it.url.encodedPath == "/session/create" })
            assertEquals("second-session", harness.requests.last().header("Sec-Vtrans-Sk"))
        }
    }

    @Test
    fun malformedAndOversizedResponsesFailWithoutReturningAnyAudio() = runBlocking {
        val malformed = listOf(
            byteArrayOf(),
            YandexVoiceOverFixtures.hex("20010a05ff"),
            ByteArray(YandexVoiceOverProtocol.MAX_RESPONSE_BYTES + 1)
        )
        malformed.forEach { bytes ->
            Harness(listOf(reply("session_response"), Reply(bytes, unknownLength = true))).use { harness ->
                assertEquals(VoiceOverResult.Failure("protocol_error"), harness.provider.translate(YandexVoiceOverFixtures.request))
                assertEquals(2, harness.requests.size)
            }
        }
    }

    @Test
    fun connectionFailureReturnsASanitizedRetryableResult() = runBlocking {
        Harness(listOf(Reply(byteArrayOf(), failure = IOException("A fixture-only sensitive network detail")))).use { harness ->
            assertEquals(VoiceOverResult.Failure("network_error", retryable = true), harness.provider.translate(YandexVoiceOverFixtures.request))
            assertEquals(1, harness.requests.size)
        }
    }

    @Test
    fun httpErrorsAndRedirectsDoNotTriggerAuthenticationOrFollowupRequests() = runBlocking {
        listOf(301, 302, 400, 401, 403, 408, 429, 500, 503).forEach { code ->
            Harness(listOf(reply("session_response"), Reply(byteArrayOf(), code))).use { harness ->
                val expected = if (code == 401 || code == 403) {
                    VoiceOverResult.NeedsLogin
                } else {
                    VoiceOverResult.Failure("http_error", code == 408 || code == 429 || code >= 500)
                }
                assertEquals(expected, harness.provider.translate(YandexVoiceOverFixtures.request))
                assertEquals(2, harness.requests.size)
                assertTrue(harness.delays.isEmpty())
            }
        }
        Harness(listOf(Reply(byteArrayOf(), 401))).use { harness ->
            assertEquals(VoiceOverResult.NeedsLogin, harness.provider.translate(YandexVoiceOverFixtures.request))
            assertEquals(1, harness.requests.size)
        }
    }

    @Test
    fun onlyTheDirectHttpsAudioOriginCanBecomePlaybackInput() = runBlocking {
        val valid = YandexVoiceOverFixtures.string("audio_url")
        val invalid = listOf(
            "http" + valid.removePrefix("https"),
            "file:///private/translated.mp3",
            "https://localhost/tts/prod/translated.mp3",
            "https://127.0.0.1/tts/prod/translated.mp3",
            "https://vtrans.s3-private.mds.yandex.net.example.org/tts/prod/audio.mp3",
            valid.replace("https://", "https://account:secret@"),
            valid.replace(".net/", ".net:8443/"),
            valid.replace("/tts/prod/", "/other/"),
            valid + "#fragment",
            valid + "\r\n",
            valid.replace('/', '\\'),
            valid + "a".repeat(16_384)
        )
        assertEquals(valid, YandexVoiceOverProvider.validatedAudioUrl(valid))
        invalid.forEach { url ->
            assertNull(YandexVoiceOverProvider.validatedAudioUrl(url))
            Harness(listOf(reply("session_response"), Reply(translation(1, audioUrl = url)))).use { harness ->
                assertEquals(VoiceOverResult.Failure("invalid_audio_url"), harness.provider.translate(YandexVoiceOverFixtures.request))
            }
        }
        Harness(listOf(reply("session_response"), Reply(translation(1)))).use { harness ->
            assertEquals(VoiceOverResult.Failure("invalid_audio_url"), harness.provider.translate(YandexVoiceOverFixtures.request))
        }
    }

    @Test
    fun isolatedClientDoesNotInheritCookiesAuthenticatorsCachesOrRedirects() {
        val original = ProxySelector.getDefault()
        ProxySelector.setDefault(null)
        val client = YandexVoiceOverProvider.newHttpClient()
        try {
            assertSame(CookieJar.NO_COOKIES, client.cookieJar)
            assertSame(Authenticator.NONE, client.authenticator)
            assertSame(Authenticator.NONE, client.proxyAuthenticator)
            assertNull(client.cache)
            assertFalse(client.followRedirects)
            assertFalse(client.followSslRedirects)
            assertFalse(client.retryOnConnectionFailure)
            assertTrue(client.interceptors.isEmpty())
            assertTrue(client.networkInterceptors.isEmpty())
            assertEquals(30_000, client.callTimeoutMillis)
        } finally {
            client.dispatcher.executorService.shutdownNow()
            client.connectionPool.evictAll()
            ProxySelector.setDefault(original)
        }
    }

    @Test
    fun cancellingPendingHttpCancelsTheCallAndClosesALateResponse() = runBlocking {
        val pending = PendingCall()
        val result = AtomicReference<VoiceOverResult?>()
        val job = launch(Dispatchers.Default) { result.set(pending.provider().translate(YandexVoiceOverFixtures.request)) }
        assertTrue(pending.started.await(5, TimeUnit.SECONDS))
        job.cancelAndJoin()
        assertTrue(pending.cancelled.get())
        assertNull(result.get())
        val closed = AtomicBoolean(false)
        val source = object : ForwardingSource(Buffer().write(YandexVoiceOverFixtures.bytes("session_response"))) {
            override fun close() {
                closed.set(true)
                super.close()
            }
        }.buffer()
        val response = Response.Builder().request(pending.request.get()).protocol(Protocol.HTTP_1_1)
            .code(200).message("Fixture").body(testBody(source, -1)).build()
        pending.callback.get().onResponse(pending.call, response)
        assertTrue(closed.get())
        assertNull(result.get())
    }

    @Test
    fun cancellingDuringPollingNeverSendsTheNextRequest() = runBlocking {
        val waiting = CompletableDeferred<Unit>()
        Harness(listOf(reply("session_response"), reply("waiting_response")), pauseOverride = {
            waiting.complete(Unit)
            awaitCancellation()
        }).use { harness ->
            val result = AtomicReference<VoiceOverResult?>()
            val job = launch { result.set(harness.provider.translate(YandexVoiceOverFixtures.request)) }
            withTimeout(5000) { waiting.await() }
            job.cancelAndJoin()
            assertNull(result.get())
            assertEquals(2, harness.requests.size)
        }
    }

    @Test
    fun ownDeadlineCancelsHungHttpButAnOuterTimeoutStillPropagates() {
        val own = PendingCall()
        assertEquals(
            VoiceOverResult.Failure("timeout", retryable = true),
            runBlocking { own.provider(timeoutMillis = 750).translate(YandexVoiceOverFixtures.request) }
        )
        assertTrue(own.cancelled.get())
        val outer = PendingCall()
        assertThrows(TimeoutCancellationException::class.java) {
            runBlocking {
                withTimeout(750) { outer.provider().translate(YandexVoiceOverFixtures.request) }
            }
        }
        assertTrue(outer.cancelled.get())
    }

    private class PendingCall {
        val call: Call = mock(Call::class.java)
        val request = AtomicReference<Request>()
        val callback = AtomicReference<Callback>()
        val started = CountDownLatch(1)
        val cancelled = AtomicBoolean(false)

        init {
            val callbackPlaceholder = mock(Callback::class.java)
            doAnswer {
                callback.set(it.getArgument(0))
                started.countDown()
                null
            }.`when`(call).enqueue(any(Callback::class.java) ?: callbackPlaceholder)
            doAnswer {
                cancelled.set(true)
                null
            }.`when`(call).cancel()
        }

        fun provider(timeoutMillis: Long = 600_000) = YandexVoiceOverProvider(
            Call.Factory {
                request.set(it)
                call
            },
            { System.nanoTime() / 1_000_000 },
            { awaitCancellation() },
            { YandexVoiceOverFixtures.string("uuid") },
            timeoutMillis
        )
    }

    private class Harness(
        replies: List<Reply>,
        timeoutMillis: Long = 600_000,
        pauseOverride: (suspend (Long) -> Unit)? = null
    ) : Closeable {
        val requests = CopyOnWriteArrayList<Request>()
        val delays = mutableListOf<Long>()
        private var now = 0L
        private val pending = ConcurrentLinkedQueue(replies)

        // The terminating interceptor never calls proceed: these tests cannot reach Yandex.
        private val client = YandexVoiceOverProvider.newHttpClient().newBuilder().addInterceptor { chain ->
            requests.add(chain.request())
            val reply = pending.poll() ?: throw IOException("Unexpected fixture request")
            reply.failure?.let { throw it }
            val body = if (reply.unknownLength) testBody(Buffer().write(reply.body), -1) else reply.body.toResponseBody(PROTOBUF)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(reply.code).message("Fixture")
                .header("Location", "https://example.invalid/never-follow")
                .header("Set-Cookie", "account=never-forward; Secure")
                .body(body).build()
        }.build()
        val provider = YandexVoiceOverProvider(
            client,
            { now },
            { millis ->
                delays.add(millis)
                if (pauseOverride != null) pauseOverride(millis) else now += millis
            },
            { YandexVoiceOverFixtures.string("uuid") },
            timeoutMillis
        )

        override fun close() {
            client.dispatcher.cancelAll()
            client.dispatcher.executorService.shutdownNow()
            client.connectionPool.evictAll()
        }
    }

    private data class Reply(
        val body: ByteArray,
        val code: Int = 200,
        val unknownLength: Boolean = false,
        val failure: IOException? = null
    )

    companion object {
        private val PROTOBUF = "application/x-protobuf".toMediaType()
        private fun reply(name: String) = Reply(YandexVoiceOverFixtures.bytes(name))
        private fun body(request: Request): ByteArray = Buffer().also { requireNotNull(request.body).writeTo(it) }.readByteArray()

        private fun translation(status: Int, remaining: Int? = null, audioUrl: String? = null): ByteArray = message {
            if (audioUrl != null) writeString(1, audioUrl)
            writeInt32(4, status)
            if (remaining != null) writeInt32(5, remaining)
        }

        private fun session(key: String, expires: Int): ByteArray = message {
            writeString(1, key)
            writeInt32(2, expires)
        }

        private fun message(write: CodedOutputStream.() -> Unit): ByteArray = ByteArrayOutputStream().also { bytes ->
            val output = CodedOutputStream.newInstance(bytes)
            output.write()
            output.flush()
        }.toByteArray()

        private fun testBody(buffer: BufferedSource, length: Long): ResponseBody = object : ResponseBody() {
            override fun contentType(): MediaType = PROTOBUF
            override fun contentLength(): Long = length
            override fun source(): BufferedSource = buffer
        }
    }
}
