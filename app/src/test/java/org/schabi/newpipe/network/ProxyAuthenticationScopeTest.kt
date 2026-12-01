/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.network

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.SocketAddress
import java.net.URI
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousBackend

/** Socket fixtures exercise the redirect, 407 retry, and actual connected proxy together. */
class ProxyAuthenticationScopeTest {
    private val previousDownloader = DownloaderImpl.getInstance()
    private val previousBackend = InvidiousBackend.isEnabled()
    private val previousInstance = runCatching { InvidiousBackend.getInstance() }.getOrDefault("")
    private val clients = mutableListOf<OkHttpClient>()
    private val authentications = AtomicInteger()
    private val authenticator = Authenticator { route, response ->
        val request = ProxyAuthenticationScope.authenticationRequest(response.request, route?.proxy)
        if (route == null || request.header("Proxy-Authorization") != null) {
            null
        } else {
            authentications.incrementAndGet()
            ProxyAuthenticationScope.markGenerated(
                request.newBuilder().header("Proxy-Authorization", PROXY_CREDENTIAL).build(),
                route.proxy
            )
        }
    }

    @Test
    fun rejectedGeneratedProxyCredentialsAreNotRetriedIndefinitely() {
        HttpServer(3) { index -> if (index == 0) Reply(302, "http://destination.fixture.test/final") else Reply(407) }.use { proxy ->
            val client = downloader(false, OkHttpClient.Builder().proxy(proxy.address))

            client.newCall(request("http://origin.fixture.test/start")).execute().use {
                assertEquals(407, it.code)
            }

            assertEquals(1, authentications.get())
            assertEquals(listOf(null, null, PROXY_CREDENTIAL), proxy.requests().map { it["proxy-authorization"] })
        }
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
    fun freshProxyAuthenticationAfterRedirectSurvivesBothRedirectImplementations() {
        for (backend in listOf(false, true)) {
            HttpServer(3) { index ->
                when (index) {
                    0 -> Reply(302, "http://destination.fixture.test/final")
                    1 -> Reply(407)
                    else -> Reply(200)
                }
            }.use { proxy ->
                val client = downloader(backend, OkHttpClient.Builder().proxy(proxy.address))
                val before = authentications.get()

                client.newCall(
                    request("http://origin.fixture.test/start").newBuilder()
                        .header("Proxy-Authorization", "Caller fixture").build()
                ).execute().use {
                    assertEquals(200, it.code)
                }

                val requests = proxy.requests()
                assertEquals(1, authentications.get() - before)
                assertEquals(listOf("Caller fixture", null, PROXY_CREDENTIAL), requests.map { it["proxy-authorization"] })
                assertEquals("session=fixture", requests.first()["cookie"])
                requests.drop(1).forEach {
                    assertNull(it["cookie"])
                    assertNull(it["authorization"])
                }
            }
        }
    }

    @Test
    fun generatedProxyCredentialsDoNotFollowRedirectsToAnotherProxyOrDirectRoute() {
        for (direct in listOf(false, true)) {
            HttpServer(1) { Reply(200) }.use { destination ->
                val target = "http://destination.fixture.test:${destination.port}/final"
                HttpServer(2) { index -> if (index == 0) Reply(407) else Reply(302, target) }.use { origin ->
                    val selector = object : ProxySelector() {
                        override fun select(uri: URI): List<Proxy> = listOf(
                            if (uri.host == "origin.fixture.test") {
                                origin.address
                            } else if (direct) {
                                Proxy.NO_PROXY
                            } else {
                                destination.address
                            }
                        )

                        override fun connectFailed(uri: URI, address: SocketAddress, failure: IOException) = Unit
                    }
                    val client = downloader(
                        false,
                        OkHttpClient.Builder().proxySelector(selector)
                            .dns { listOf(InetAddress.getByName("127.0.0.1")) }
                    )
                    val before = authentications.get()

                    client.newCall(request("http://origin.fixture.test/start")).execute().use {
                        assertEquals(200, it.code)
                    }

                    assertEquals(1, authentications.get() - before)
                    assertEquals(listOf(null, PROXY_CREDENTIAL), origin.requests().map { it["proxy-authorization"] })
                    val received = destination.requests().single()
                    assertNull("Proxy credentials leaked when direct=$direct", received["proxy-authorization"])
                    assertNull(received["cookie"])
                    assertNull(received["authorization"])
                }
            }
        }
    }

    @Test
    fun changedOrAdditionalHeadersCannotReuseAnAuthenticatorsTag() {
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 8080))
        val caller = request("http://origin.fixture.test/start").newBuilder()
            .header("Proxy-Authorization", PROXY_CREDENTIAL).build()
        assertFalse(ProxyAuthenticationScope.isGeneratedFor(caller, proxy))
        val generated = ProxyAuthenticationScope.markGenerated(caller, proxy)
        assertTrue(ProxyAuthenticationScope.isGeneratedFor(generated, proxy))
        assertFalse(ProxyAuthenticationScope.isGeneratedFor(generated, Proxy.NO_PROXY))
        assertFalse(ProxyAuthenticationScope.isGeneratedFor(generated, null))
        assertFalse(ProxyAuthenticationScope.isGeneratedFor(generated, Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 8081))))
        assertFalse(ProxyAuthenticationScope.isGeneratedFor(generated.newBuilder().header("Proxy-Authorization", "Replacement").build(), proxy))
        assertFalse(ProxyAuthenticationScope.isGeneratedFor(generated.newBuilder().addHeader("Proxy-Authorization", PROXY_CREDENTIAL).build(), proxy))
        assertFalse(ProxyAuthenticationScope.isGeneratedFor(generated.newBuilder().removeHeader("Proxy-Authorization").build(), proxy))
        assertFalse(ProxyAuthenticationScope.isGeneratedFor(ProxyAuthenticationScope.markGenerated(caller, Proxy.NO_PROXY), Proxy.NO_PROXY))
    }

    private fun downloader(backend: Boolean, builder: OkHttpClient.Builder): OkHttpClient {
        InvidiousBackend.configure(backend, if (backend) "https://instance.example" else "")
        return DownloaderImpl.init(builder.proxyAuthenticator(authenticator).callTimeout(5, TimeUnit.SECONDS)).client
            .also { clients += it }
    }

    private fun request(url: String) = Request.Builder().url(url)
        .header("Cookie", "session=fixture").header("Authorization", "Bearer fixture").build()

    private data class Reply(val code: Int, val location: String? = null)

    private class HttpServer(count: Int, reply: (Int) -> Reply) : AutoCloseable {
        private val listener = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 5000 }
        val port: Int get() = listener.localPort
        val address = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))
        private val executor = Executors.newSingleThreadExecutor()
        private val observed = executor.submit<List<Map<String, String>>> {
            (0 until count).map { index ->
                listener.accept().use { socket ->
                    socket.soTimeout = 5000
                    val input = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    input.readLine() ?: throw IOException("Missing request line")
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val header = input.readLine() ?: throw IOException("Incomplete request")
                        if (header.isEmpty()) break
                        val split = header.indexOf(':')
                        headers[header.substring(0, split).lowercase(Locale.ROOT)] = header.substring(split + 1).trim()
                    }
                    val response = reply(index)
                    val location = response.location?.let { "Location: $it\r\n" }.orEmpty()
                    val authenticate = if (response.code == 407) "Proxy-Authenticate: Basic realm=\"fixture\"\r\n" else ""
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 ${response.code} Fixture\r\n$location${authenticate}Content-Length: 2\r\nConnection: close\r\n\r\nok".toByteArray(Charsets.ISO_8859_1))
                        flush()
                    }
                    headers
                }
            }
        }

        fun requests(): List<Map<String, String>> = observed.get(5, TimeUnit.SECONDS)

        override fun close() {
            listener.close()
            executor.shutdownNow()
        }
    }

    companion object {
        private val PROXY_CREDENTIAL = Credentials.basic("fixture-user", "fixture-password")
    }
}
