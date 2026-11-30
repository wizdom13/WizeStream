/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.network

import android.app.Application
import io.reactivex.rxjava3.core.Single
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousBackend
import org.schabi.newpipe.extractor.stream.SubtitlesStream
import org.schabi.newpipe.player.ui.SecondaryCaptionLoader
import org.schabi.newpipe.transcript.TranscriptRepository

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CaptionProviderHeadersTest {
    private val previousDownloader = DownloaderImpl.getInstance()
    private val previousInvidious = InvidiousBackend.isEnabled()
    private val previousInstance = runCatching { InvidiousBackend.getInstance() }.getOrDefault("")
    private lateinit var downloader: DownloaderImpl

    @Before
    fun configureLocalTransport() {
        InvidiousBackend.configure(false, "")
        downloader = DownloaderImpl.init(OkHttpClient.Builder().proxy(Proxy.NO_PROXY))
    }

    @After
    fun restoreTransport() {
        downloader.client.dispatcher.cancelAll()
        downloader.client.connectionPool.evictAll()
        downloader.client.dispatcher.executorService.shutdownNow()
        DownloaderImpl::class.java.getDeclaredField("instance").apply { isAccessible = true }
            .set(null, previousDownloader)
        InvidiousBackend.configure(previousInvidious, previousInstance)
    }

    @Test
    fun bothConsumersKeepProviderHeadersAndSignedQueriesAcrossSameOriginRedirects() {
        forEachBackendAndReader { reader ->
            LocalServer(2) { request ->
                if (request.line.contains("/start?")) Reply(302, location = "/captions.vtt?sig=a%2Fb&part=1") else Reply()
            }.use { server ->
                assertEquals("Provider caption", load(reader, server.url("/start?sig=original%2Fquery")).blockingGet())
                val requests = server.requests()
                assertEquals("GET /start?sig=original%2Fquery HTTP/1.1", requests.first().line)
                assertEquals("GET /captions.vtt?sig=a%2Fb&part=1 HTTP/1.1", requests.last().line)
                for (request in requests) {
                    HEADERS.forEach { (name, value) -> assertEquals(value, request.headers[name.lowercase(Locale.ROOT)]) }
                }
            }
        }
    }

    @Test
    fun credentialsStayRemovedWhenRedirectsLeaveAndReturnToTheOriginalOrigin() {
        forEachBackendAndReader { reader ->
            lateinit var origin: LocalServer
            LocalServer(1) { Reply(302, location = origin.url("/returned")) }.use { external ->
                LocalServer(2) { request ->
                    if (request.line.contains("/start ")) Reply(302, location = external.url("/external")) else Reply()
                }.use { source ->
                    origin = source
                    assertEquals("Provider caption", load(reader, source.url("/start")).blockingGet())
                    val originalRequests = source.requests()
                    assertEquals("Bearer fixture", originalRequests.first().headers["authorization"])
                    for (request in external.requests() + originalRequests.last()) {
                        for (header in listOf("authorization", "cookie", "cookie2", "proxy-authorization")) {
                            assertFalse("$header escaped its origin", header in request.headers)
                        }
                        assertEquals(HEADERS["Referer"], request.headers["referer"])
                        assertEquals(HEADERS["User-Agent"], request.headers["user-agent"])
                    }
                }
            }
        }
    }

    @Test
    fun providerHeadersDoNotCarryIntoAnotherTrack() {
        forEachBackendAndReader { reader ->
            LocalServer(2) { Reply() }.use { server ->
                assertEquals("Provider caption", load(reader, server.url("/private")).blockingGet())
                assertEquals("Provider caption", load(reader, server.url("/public"), emptyMap()).blockingGet())
                val public = server.requests().last()
                for (header in listOf("authorization", "cookie", "cookie2", "proxy-authorization", "referer")) {
                    assertFalse("$header leaked into another track", header in public.headers)
                }
            }
        }
    }

    @Test
    fun oversizedBodiesAndRedirectLoopsRemainBounded() {
        forEachBackendAndReader { reader ->
            LocalServer(1) { Reply(length = SecondaryCaptionLoader.MAX_BYTES.toLong() + 1, body = "") }.use { server ->
                load(reader, server.url()).test().awaitDone(5, TimeUnit.SECONDS)
                    .assertNoValues().assertError(IllegalArgumentException::class.java)
            }
            LocalServer(21) { Reply(302, location = "/loop") }.use { server ->
                load(reader, server.url()).test().awaitDone(5, TimeUnit.SECONDS)
                    .assertNoValues().assertError(IOException::class.java)
                assertEquals(21, server.requests().size)
            }
        }
    }

    @Test
    fun disposalCancelsTheActiveCallAfterRedirecting() {
        forEachBackendAndReader { reader ->
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val calls = CopyOnWriteArrayList<Call>()
            LocalServer(2) { request ->
                if (request.line.contains("/start ")) {
                    Reply(302, location = "/pending")
                } else {
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    Reply(allowDisconnect = true)
                }
            }.use { server ->
                val observer = load(reader, server.url("/start"), remoteCall = { request ->
                    CaptionHttpSource.newCall(request).also(calls::add)
                }).test()
                try {
                    assertTrue("Redirected caption request did not start", entered.await(5, TimeUnit.SECONDS))
                    observer.dispose()
                    assertEquals(2, calls.size)
                    assertTrue("Disposal did not cancel the active HTTP call", calls.last().isCanceled())
                    observer.assertNoValues()
                } finally {
                    observer.dispose()
                    release.countDown()
                }
            }
        }
    }

    @Test
    fun blockedInitialYoutubeUrlsNeverCreateATransportCall() {
        InvidiousBackend.configure(true, INSTANCE_URL)
        for (reader in Reader.entries) {
            for (url in listOf("https://www.youtube.com/api/timedtext?v=fixture", "https://rr1.googlevideo.com/captions.vtt")) {
                val requests = CopyOnWriteArrayList<Request>()
                val observer = load(reader, url, remoteCall = { request ->
                    requests += request
                    responseCall(request)
                }).test().awaitDone(5, TimeUnit.SECONDS)

                assertEquals("$reader must reject $url before creating a transport call", 0, requests.size)
                observer.assertNoValues().assertError(IOException::class.java)
            }
        }
    }

    @Test
    fun unapprovedInstanceRedirectStopsBeforeCreatingAnotherTransportCall() {
        InvidiousBackend.configure(true, INSTANCE_URL)
        for (reader in Reader.entries) {
            val source = "$INSTANCE_URL/captions.vtt"
            val external = "https://unapproved.example/captions.vtt"
            val requests = CopyOnWriteArrayList<Request>()
            val observer = load(reader, source, remoteCall = { request ->
                requests += request
                if (request.url.toString() == source) responseCall(request, 302, external) else responseCall(request)
            }).test().awaitDone(5, TimeUnit.SECONDS)

            assertEquals("$reader must stop before the unapproved destination", listOf(source), requests.map { it.url.toString() })
            observer.assertNoValues().assertError(IOException::class.java)
        }
    }

    private fun forEachBackendAndReader(scenario: (Reader) -> Unit) {
        for (enabled in listOf(false, true)) {
            InvidiousBackend.configure(enabled, INSTANCE_URL)
            for (reader in Reader.entries) {
                try {
                    scenario(reader)
                } catch (failure: AssertionError) {
                    throw AssertionError("Invidious enabled=$enabled, reader=$reader", failure)
                }
            }
        }
    }

    private fun responseCall(request: Request, code: Int = 200, location: String? = null): Call {
        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(code).message("Fixture").body(CAPTIONS.toResponseBody()).apply {
                location?.let { header("Location", it) }
            }.build()
        return mock(Call::class.java).also { `when`(it.execute()).thenReturn(response) }
    }

    private fun load(
        reader: Reader,
        url: String,
        headers: Map<String, String> = HEADERS,
        remoteCall: (Request) -> Call = CaptionHttpSource::newCall
    ): Single<String> {
        val context: Application = RuntimeEnvironment.getApplication()
        val track = SubtitlesStream.Builder().setId("test").setContent(url, true)
            .setLanguageCode("en").setAutoGenerated(false).setMediaFormat(MediaFormat.VTT)
            .setRequestHeaders(headers).build()
        return when (reader) {
            Reader.SECONDARY -> SecondaryCaptionLoader.load(context, track, remoteCall = remoteCall)
                .map { it.getCues(1_250_000).single().text.toString() }

            Reader.TRANSCRIPT -> TranscriptRepository.load(context, track, remoteCall = remoteCall)
                .map { it.single().text }
        }
    }

    private enum class Reader { SECONDARY, TRANSCRIPT }
    private data class ObservedRequest(val line: String, val headers: Map<String, String>)
    private data class Reply(
        val code: Int = 200,
        val location: String? = null,
        val body: String = CAPTIONS,
        val length: Long = body.toByteArray(Charsets.UTF_8).size.toLong(),
        val allowDisconnect: Boolean = false
    )

    private class LocalServer(count: Int, response: (ObservedRequest) -> Reply) : AutoCloseable {
        private val socket = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 5000 }
        private val executor = Executors.newSingleThreadExecutor()
        private val received = executor.submit<List<ObservedRequest>> {
            (0 until count).map {
                socket.accept().use { connection ->
                    connection.soTimeout = 5000
                    val input = connection.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    val line = input.readLine()
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val header = input.readLine() ?: break
                        if (header.isEmpty()) break
                        val split = header.indexOf(':')
                        if (split > 0) headers[header.substring(0, split).lowercase(Locale.ROOT)] = header.substring(split + 1).trim()
                    }
                    val request = ObservedRequest(line, headers)
                    val reply = response(request)
                    val location = reply.location?.let { "Location: $it\r\n" }.orEmpty()
                    try {
                        val output = connection.getOutputStream()
                        output.write("HTTP/1.1 ${reply.code} Fixture\r\n${location}Content-Length: ${reply.length}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                        output.write(reply.body.toByteArray(Charsets.UTF_8))
                        output.flush()
                    } catch (error: IOException) {
                        if (!reply.allowDisconnect) throw error
                    }
                    request
                }
            }
        }

        fun url(path: String = "/captions") = "http://127.0.0.1:${socket.localPort}$path"
        fun requests(): List<ObservedRequest> = received.get(5, TimeUnit.SECONDS)

        override fun close() {
            socket.close()
            executor.shutdownNow()
        }
    }

    companion object {
        private const val INSTANCE_URL = "https://instance.example"
        private const val CAPTIONS = "WEBVTT\n\n00:01.250 --> 00:02.000\nProvider caption\n"
        private val HEADERS = mapOf(
            "Authorization" to "Bearer fixture",
            "Cookie" to "session=fixture",
            "Cookie2" to "legacy=fixture",
            "Proxy-Authorization" to "Proxy fixture",
            "Referer" to "https://publisher.example/watch",
            "User-Agent" to "Caption fixture"
        )
    }
}
