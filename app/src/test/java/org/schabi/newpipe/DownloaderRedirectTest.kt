/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe

import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousBackend

/** Real sockets exercise OkHttp's follow-up handling as well as the manual Invidious path. */
class DownloaderRedirectTest {
    private val previousDownloader = runCatching { DownloaderImpl.getInstance() }.getOrNull()
    private val previousBackend = InvidiousBackend.isEnabled()
    private val previousInstance = runCatching { InvidiousBackend.getInstance() }.getOrDefault("")
    private val clients = mutableListOf<OkHttpClient>()

    @Before
    fun disableBackend() {
        InvidiousBackend.configure(false, "")
    }

    @After
    fun restoreTransport() {
        clients.forEach {
            it.dispatcher.cancelAll()
            it.connectionPool.evictAll()
            it.dispatcher.executorService.shutdownNow()
        }
        DownloaderImpl::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, previousDownloader)
        InvidiousBackend.configure(previousBackend, previousInstance)
    }

    @Test
    fun synchronousRequestsReturnUnfollowedLocationInBothBackendModes() {
        for (backend in listOf(false, true)) {
            val downloader = downloader(backend)
            LocalServer(1) { Reply(302, "/not-requested?sig=a%2Fb") }.use { server ->
                val response = downloader.execute(request(server.url(), follow = false))
                assertEquals(302, response.responseCode())
                assertEquals("/not-requested?sig=a%2Fb", response.getHeader("Location"))
                assertEquals(server.url(), response.latestUrl())
                assertEquals(1, server.requests().size)
                assertEquals(!backend, downloader.client.followRedirects)
            }
        }
    }

    @Test
    fun asynchronousRequestsReturnUnfollowedLocationInBothBackendModes() {
        for (backend in listOf(false, true)) {
            val downloader = downloader(backend)
            LocalServer(1) { Reply(302, "/not-requested") }.use { server ->
                val response = async(downloader, request(server.url(), follow = false))
                assertEquals(302, response.responseCode())
                assertEquals("/not-requested", response.getHeader("Location"))
                assertEquals(1, server.requests().size)
            }
        }
    }

    @Test
    fun requestStreamingReturnsUnfollowedLocationInBothBackendModes() {
        for (backend in listOf(false, true)) {
            val downloader = downloader(backend)
            LocalServer(1) { Reply(302, "https://other.example/not-requested") }.use { server ->
                downloader.getStreaming(request(server.url(), follow = false), 2500).use { response ->
                    assertEquals(302, response.responseCode())
                    assertEquals("https://other.example/not-requested", response.getHeader("Location"))
                    assertEquals(server.url(), response.latestUrl())
                    assertEquals("fixture", response.body().reader().readText())
                }
                assertEquals(1, server.requests().size)
                assertEquals(!backend, downloader.client.followRedirects)
            }
        }
    }

    @Test
    fun sameOriginRedirectsRetainProviderHeadersAndSignedQuery() {
        for (backend in listOf(false, true)) {
            val downloader = downloader(backend)
            LocalServer(2) { if (it.path == "/start") Reply(302, "/final?sig=a%2Fb") else Reply() }.use { server ->
                val result = downloader.execute(request(server.url()))
                assertEquals(server.url("/final?sig=a%2Fb"), result.latestUrl())
                assertEquals("fixture", result.responseBody())
                server.requests().forEach { observed ->
                    HEADERS.forEach { (name, values) -> assertEquals(values.single(), observed.headers[name.lowercase(Locale.ROOT)]) }
                }
            }
        }
    }

    @Test
    fun explicitCredentialsAreRemovedOnCrossOriginRedirectsForEveryEntryPoint() {
        for (entryPoint in EntryPoint.entries) {
            val downloader = downloader()
            LocalServer(1) { Reply() }.use { destination ->
                LocalServer(1) { Reply(302, destination.url("/final")) }.use { origin ->
                    when (entryPoint) {
                        EntryPoint.SYNC -> assertEquals(200, downloader.execute(request(origin.url())).responseCode())

                        EntryPoint.ASYNC -> assertEquals(200, async(downloader, request(origin.url())).responseCode())

                        EntryPoint.STREAM -> downloader.getStreaming(origin.url(), HEADERS, null).use { assertEquals("fixture", it.body().reader().readText()) }

                        EntryPoint.REQUEST_STREAM -> downloader.getStreaming(request(origin.url()), 5000).use { assertEquals("fixture", it.body().reader().readText()) }

                        EntryPoint.POST_STREAM -> downloader.postStreaming(origin.url(), HEADERS, "body".toByteArray(), null).use {
                            assertEquals("fixture", it.body().reader().readText())
                        }

                        EntryPoint.CLIENT -> downloader.client.newCall(
                            okhttp3.Request.Builder().url(origin.url()).apply { HEADERS.forEach { (key, values) -> header(key, values.single()) } }.build()
                        ).execute().use { assertEquals("fixture", it.body!!.string()) }
                    }
                    assertEquals("session=fixture", origin.requests().single().headers["cookie"])
                    assertSanitized(destination.requests().single())
                }
            }
        }
    }

    @Test
    fun credentialsRemainRemovedWhenRedirectsReturnToTheOriginalOrigin() {
        val downloader = downloader()
        lateinit var origin: LocalServer
        LocalServer(1) { Reply(302, origin.url("/returned")) }.use { external ->
            LocalServer(2) { if (it.path == "/start") Reply(302, external.url()) else Reply() }.use { server ->
                origin = server
                assertEquals(server.url("/returned"), downloader.execute(request(server.url())).latestUrl())
                assertSanitized(external.requests().single())
                val requests = server.requests()
                assertEquals("session=fixture", requests.first().headers["cookie"])
                assertSanitized(requests.last())
            }
        }
    }

    @Test
    fun changingOnlyTheHostnameStillStripsCookies() {
        val downloader = downloader()
        lateinit var server: LocalServer
        LocalServer(2) { if (it.path == "/start") Reply(302, server.url("/final").replace("127.0.0.1", "localhost")) else Reply() }.use {
            server = it
            downloader.execute(request(server.url()))
            assertSanitized(server.requests().last())
        }
    }

    @Test
    fun streamingPostRetainsBodyOn307AndConvertsToGetOn302() {
        for (code in listOf(302, 307, 308)) {
            for (backend in listOf(false, true)) {
                val downloader = downloader(backend)
                LocalServer(2) { if (it.path == "/start") Reply(code, "/final") else Reply() }.use { server ->
                    downloader.postStreaming(server.url(), HEADERS, "payload".toByteArray(), null).close()
                    val requests = server.requests()
                    assertEquals("payload", requests.first().body)
                    assertEquals(if (code == 302) "GET" else "POST", requests.last().method)
                    assertEquals(if (code == 302) "" else "payload", requests.last().body)
                }
            }
        }
    }

    @Test
    fun derivedClientKeepsItsExplicitRedirectSetting() {
        val downloader = downloader()
        LocalServer(1) { Reply(302, "/not-requested") }.use { server ->
            val client = downloader.client.newBuilder().followRedirects(false).followSslRedirects(false).build()
            client.newCall(okhttp3.Request.Builder().url(server.url()).build()).execute().use {
                assertEquals(302, it.code)
            }
            assertEquals(1, server.requests().size)
            assertFalse(client.followRedirects)
            assertTrue(downloader.client.followRedirects)
        }
    }

    private fun downloader(backend: Boolean = false): DownloaderImpl {
        InvidiousBackend.configure(backend, if (backend) "https://instance.example" else "")
        return DownloaderImpl.init(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).callTimeout(5, TimeUnit.SECONDS)).also { clients += it.client }
    }

    private fun request(url: String, follow: Boolean = true): Request = Request.newBuilder().get(url).headers(HEADERS).followRedirects(follow).build()

    private fun async(downloader: DownloaderImpl, request: Request): Response {
        val result = CompletableFuture<Response>()
        downloader.executeAsync(
            request,
            object : Downloader.AsyncCallback {
                override fun onSuccess(response: Response) {
                    result.complete(response)
                }
                override fun onError(error: Exception) {
                    result.completeExceptionally(error)
                }
            }
        )
        return result.get(5, TimeUnit.SECONDS)
    }

    private fun assertSanitized(request: ObservedRequest) {
        for (name in listOf("cookie", "cookie2", "authorization", "proxy-authorization")) assertNull(name, request.headers[name])
        assertEquals("https://provider.example/watch", request.headers["referer"])
        assertEquals("Fixture", request.headers["user-agent"])
    }

    private enum class EntryPoint { SYNC, ASYNC, STREAM, REQUEST_STREAM, POST_STREAM, CLIENT }
    private data class ObservedRequest(val method: String, val path: String, val headers: Map<String, String>, val body: String)
    private data class Reply(val code: Int = 200, val location: String? = null)

    private class LocalServer(count: Int, reply: (ObservedRequest) -> Reply) : AutoCloseable {
        private val listener = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 5000 }
        private val executor = Executors.newSingleThreadExecutor()
        private val observed = executor.submit<List<ObservedRequest>> {
            (0 until count).map {
                listener.accept().use { socket ->
                    socket.soTimeout = 5000
                    val input = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    val line = input.readLine().split(' ')
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val header = input.readLine() ?: throw IOException("Incomplete request")
                        if (header.isEmpty()) break
                        val split = header.indexOf(':')
                        headers[header.substring(0, split).lowercase(Locale.ROOT)] = header.substring(split + 1).trim()
                    }
                    val body = CharArray(headers["content-length"]?.toInt() ?: 0)
                    var read = 0
                    while (read < body.size) {
                        val received = input.read(body, read, body.size - read)
                        if (received < 0) throw IOException("Incomplete body")
                        read += received
                    }
                    val request = ObservedRequest(line[0], line[1], headers, String(body))
                    val response = reply(request)
                    val location = response.location?.let { "Location: $it\r\n" }.orEmpty()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 ${response.code} Fixture\r\n${location}Content-Length: 7\r\nConnection: close\r\n\r\nfixture".toByteArray(Charsets.ISO_8859_1))
                        flush()
                    }
                    request
                }
            }
        }

        fun url(path: String = "/start") = "http://127.0.0.1:${listener.localPort}$path"
        fun requests(): List<ObservedRequest> = observed.get(5, TimeUnit.SECONDS)
        override fun close() {
            listener.close()
            executor.shutdownNow()
        }
    }

    companion object {
        private val HEADERS = mapOf(
            "Cookie" to listOf("session=fixture"),
            "Cookie2" to listOf("legacy=fixture"),
            "Authorization" to listOf("Bearer fixture"),
            "Proxy-Authorization" to listOf("Proxy fixture"),
            "Referer" to listOf("https://provider.example/watch"),
            "User-Agent" to listOf("Fixture")
        )
    }
}
