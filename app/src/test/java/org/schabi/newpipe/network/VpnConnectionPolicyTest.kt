/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.SocketFactory
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.player.datasource.ManagedMediaHttp

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class VpnConnectionPolicyTest {
    private val direct = Executor { it.run() }
    private val loopback = InetAddress.getByName("127.0.0.1")

    @Test
    fun missingVpnBlocksBeforeDnsProxyOrRequestInterceptors() {
        val touches = AtomicInteger()
        val base = OkHttpClient.Builder().dns {
            touches.incrementAndGet()
            listOf(loopback)
        }
            .addInterceptor {
                touches.incrementAndGet()
                it.proceed(it.request())
            }.build()
        val policy = VpnConnectionPolicy({ VpnRoute(true, null) }, direct)
        val call = policy.client(base).newCall(Request.Builder().url("https://private.example/stream").build())
        assertThrows(VpnRequiredException::class.java) { call.execute() }
        assertEquals(0, touches.get())
        val url = URL(
            null,
            "https://private.example/stream",
            object : URLStreamHandler() {
                override fun openConnection(url: URL): URLConnection {
                    touches.incrementAndGet()
                    error("Must not open")
                }
            }
        )
        assertThrows(VpnRequiredException::class.java) { policy.openConnection(url, null) { it } }
        assertEquals(0, touches.get())
    }

    @Test
    fun delayedCallsCannotUseTheirOldRouteAndNewVpnRequestsBindDnsAndSockets() {
        var route = VpnRoute(false, null)
        val policy = VpnConnectionPolicy({ route }, direct)
        val base = OkHttpClient.Builder().dns { listOf(loopback) }.build()
        val original = policy.client(base)
        assertSame(base.connectionPool, original.connectionPool)
        val stale = original.newCall(Request.Builder().url("https://private.example/stream").build())
        val sockets = CountingSockets()
        val vpn = network(sockets)
        route = VpnRoute(true, vpn)
        policy.refresh()
        assertThrows(VpnRequiredException::class.java) { stale.execute() }
        val current = policy.client(base)
        assertNotSame(original.connectionPool, current.connectionPool)
        HttpFixture().use { server ->
            current.newCall(Request.Builder().url(server.url).build()).execute().use { assertEquals("ok", it.body.string()) }
            assertEquals(1, server.requests.get())
        }
        verify(vpn).getAllByName("media.fixture.test")
        assertEquals(1, sockets.created.get())
    }

    @Test
    fun enablingThePolicyCancelsAResponseBodyAfterExecuteHasReturned() {
        var route = VpnRoute(false, null)
        val policy = VpnConnectionPolicy({ route }, direct)
        val base = OkHttpClient.Builder().dns { listOf(loopback) }.readTimeout(3, TimeUnit.SECONDS).build()
        HttpFixture(holdBody = true).use { server ->
            val call = policy.client(base).newCall(Request.Builder().url(server.url).build())
            call.execute().use { response ->
                assertEquals('x'.code, response.body.byteStream().read())
                // Dispatcher no longer lists this synchronous call, but its body is still live.
                assertEquals(0, base.dispatcher.runningCallsCount())
                route = VpnRoute(true, null)
                policy.refresh()
                assertTrue(call.isCanceled())
                assertThrows(IOException::class.java) { response.body.byteStream().read() }
            }
        }
    }

    @Test
    fun vpnLossAndReplacementRetireCachedAndDerivedClientsWithoutDirectFallback() {
        var route = VpnRoute(true, network(CountingSockets()))
        val policy = VpnConnectionPolicy({ route }, direct)
        val base = OkHttpClient.Builder().build()
        val first = policy.client(base)
        val derived = first.newBuilder().callTimeout(2, TimeUnit.SECONDS).build()
        route = VpnRoute(true, null)
        policy.refresh()
        assertThrows(VpnRequiredException::class.java) { derived.newCall(Request.Builder().url("https://private.example/file").build()).execute() }
        val replacement = network(CountingSockets())
        route = VpnRoute(true, replacement)
        policy.refresh()
        assertThrows(VpnRequiredException::class.java) { first.newCall(Request.Builder().url("https://private.example/file").build()).execute() }
        assertNotSame(first.connectionPool, policy.client(base).connectionPool)
        route = VpnRoute(false, null)
        policy.refresh()
        assertSame(base.connectionPool, policy.client(base).connectionPool)
    }

    @Test
    fun urlConnectionRetainsConfigurationAndStopsOpenBodyReadsAfterLoss() {
        val url = URL("https://private.example/file")
        val delegate = FakeConnection(url)
        val vpn = network(CountingSockets())
        doReturn(delegate).`when`(vpn).openConnection(url, Proxy.NO_PROXY)
        var route = VpnRoute(true, vpn)
        val policy = VpnConnectionPolicy({ route }, direct)
        val connection = policy.openConnection(url, Proxy.NO_PROXY) { it }
        connection.requestMethod = "HEAD"
        connection.connectTimeout = 123
        connection.readTimeout = 456
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Range", "bytes=5-9")
        assertEquals("HEAD", delegate.requestMethod)
        assertEquals(123, delegate.connectTimeout)
        assertEquals(456, delegate.readTimeout)
        assertFalse(delegate.instanceFollowRedirects)
        assertEquals("bytes=5-9", delegate.getRequestProperty("Range"))
        connection.connect()
        val body = connection.inputStream
        assertEquals('a'.code, body.read())
        route = VpnRoute(true, null)
        policy.refresh()
        assertTrue(delegate.disconnected)
        assertThrows(IOException::class.java) { body.read() }
        assertThrows(IOException::class.java) { connection.connect() }
        verify(vpn).openConnection(url, Proxy.NO_PROXY)
    }

    @Test
    fun socksIsRejectedBeforeItsSocketCanBypassTheBoundFactory() {
        val vpn = network(CountingSockets())
        val policy = VpnConnectionPolicy({ VpnRoute(true, vpn) }, direct)
        val socks = Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("proxy.example", 1080))
        val base = OkHttpClient.Builder().proxy(socks).build()
        val failure = assertThrows(VpnRequiredException::class.java) {
            policy.client(base).newCall(Request.Builder().url("https://private.example/file").build()).execute()
        }
        assertFalse(failure.retryWithCurrentRoute)
        assertThrows(VpnRequiredException::class.java) { policy.openConnection(URL("https://private.example/file"), socks) { it } }
    }

    @Test
    fun requiredVpnKeepsHttpAlternativesWithoutAddingADirectRoute() {
        val socks = Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("socks.example", 1080))
        val http = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("http.example", 8080))
        assertEquals(listOf(socks, http), compatibleProxyRoutes(listOf(socks, http), false))
        assertEquals(listOf(http), compatibleProxyRoutes(listOf(socks, http), true))
        assertThrows(VpnRequiredException::class.java) { compatibleProxyRoutes(listOf(socks), true) }
        assertEquals(listOf(Proxy.NO_PROXY), compatibleProxyRoutes(listOf(Proxy.NO_PROXY), true))
    }

    @Test
    fun singleRouteConnectionReportsConnectFailureWithoutReplayingRequest() {
        val url = URL("https://private.example/file")
        val vpn = network(CountingSockets())
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("proxy.example", 8080))
        val failure = java.net.ConnectException("fixture")
        var attempts = 0
        val delegate = object : FakeConnection(url) {
            override fun getResponseCode(): Int {
                attempts++
                throw failure
            }
        }
        doReturn(delegate).`when`(vpn).openConnection(url, proxy)
        val policy = VpnConnectionPolicy({ VpnRoute(true, vpn) }, direct)
        val observed = mutableListOf<IOException>()
        val connection = policy.openObservedConnection(url, proxy, { observed.add(it) }) { it }
        try {
            assertSame(failure, assertThrows(java.net.ConnectException::class.java) { connection.responseCode })
            assertEquals(listOf(failure), observed)
            assertEquals(1, attempts)
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun onlyTheAppsActiveInternetVpnAuthorizesRequests() {
        val manager = mock(ConnectivityManager::class.java)
        val active = network(CountingSockets())
        doReturn(active).`when`(manager).activeNetwork
        val capabilities = mock(NetworkCapabilities::class.java)
        doReturn(true).`when`(capabilities).hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        doReturn(capabilities).`when`(manager).getNetworkCapabilities(active)
        assertEquals(VpnRoute(true, null), VpnNetworkPolicy.routeFor(manager, true))
        doReturn(true).`when`(capabilities).hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        assertEquals(VpnRoute(true, active), VpnNetworkPolicy.routeFor(manager, true))
        doReturn(false).`when`(capabilities).hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        assertEquals(VpnRoute(true, null), VpnNetworkPolicy.routeFor(manager, true))
        assertEquals(VpnRoute(true, null), VpnNetworkPolicy.routeFor(null, true))
        assertEquals(VpnRoute(false, null), VpnNetworkPolicy.routeFor(null, false))
    }

    @Test
    fun genericMediaKeepsGetRangeAndIcyHeadersWithoutExtractorAccountCookies() {
        val sockets = CountingSockets()
        val vpn = network(sockets)
        val policy = VpnConnectionPolicy({ VpnRoute(true, vpn) }, direct)
        val base = OkHttpClient.Builder().cookieJar(object : CookieJar {
            override fun loadForRequest(url: HttpUrl) = listOf(Cookie.Builder().name("account").value("private").domain(url.host).build())
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
        }).addInterceptor { it.proceed(it.request().newBuilder().header("X-Extractor-Account", "private").build()) }.build()
        val calls = Call.Factory { ManagedMediaHttp.mediaClient(policy.client(base)).newCall(it) }
        HttpFixture(reply = "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 2-5/10\r\nContent-Length: 4\r\nicy-name: Fixture\r\nConnection: close\r\n\r\ndata").use { server ->
            val source = ManagedMediaHttp.factory(calls).createDataSource()
            try {
                val request = DataSpec.Builder().setUri(Uri.parse(server.url)).setPosition(2).setLength(4)
                    .setHttpRequestHeaders(mapOf("Icy-MetaData" to "1")).build()
                assertEquals(4, source.open(request))
                val bytes = ByteArray(4)
                assertEquals(4, source.read(bytes, 0, 4))
                assertEquals("data", bytes.decodeToString())
                assertEquals(listOf("Fixture"), source.responseHeaders.entries.first { it.key.equals("icy-name", true) }.value)
                val received = server.received.get()
                assertEquals("GET /stream HTTP/1.1", received.first())
                assertTrue(received.any { it.equals("Range: bytes=2-5", true) })
                assertTrue(received.any { it.equals("Icy-MetaData: 1", true) })
                assertTrue(received.any { it == "User-Agent: ${DownloaderImpl.USER_AGENT}" })
                assertFalse(received.any { it.startsWith("Cookie:", true) || it.startsWith("X-Extractor-Account:", true) })
                assertEquals(1, sockets.created.get())
                verify(vpn).getAllByName("media.fixture.test")
            } finally {
                source.close()
            }
        }
    }

    @Test
    fun cachedMediaFactoryRechecksThePolicyBeforeDns() {
        var route = VpnRoute(false, null)
        val policy = VpnConnectionPolicy({ route }, direct)
        val lookups = AtomicInteger()
        val base = OkHttpClient.Builder().dns {
            lookups.incrementAndGet()
            listOf(loopback)
        }.build()
        val factory = ManagedMediaHttp.factory(Call.Factory { policy.client(base).newCall(it) })
        route = VpnRoute(true, null)
        val source = factory.createDataSource()
        try {
            val error = assertThrows(HttpDataSource.HttpDataSourceException::class.java) {
                source.open(DataSpec(Uri.parse("https://private.example/media")))
            }
            assertTrue(generateSequence(error as Throwable) { it.cause }.any { it is VpnRequiredException })
            assertEquals(0, lookups.get())
        } finally {
            source.close()
        }
    }

    @Test
    fun mediaBodyStopsAfterHeadersWhenTheVpnRequirementChanges() {
        var route = VpnRoute(false, null)
        val policy = VpnConnectionPolicy({ route }, direct)
        val base = OkHttpClient.Builder().dns { listOf(loopback) }.readTimeout(3, TimeUnit.SECONDS).build()
        HttpFixture(holdBody = true).use { server ->
            val source = ManagedMediaHttp.factory(Call.Factory { policy.client(base).newCall(it) }).createDataSource()
            try {
                source.open(DataSpec(Uri.parse(server.url)))
                assertEquals(1, source.read(ByteArray(1), 0, 1))
                route = VpnRoute(true, null)
                policy.refresh()
                val error = assertThrows(HttpDataSource.HttpDataSourceException::class.java) { source.read(ByteArray(1), 0, 1) }
                assertTrue(generateSequence(error as Throwable) { it.cause }.any { it is VpnRequiredException })
            } finally {
                source.close()
            }
        }
    }

    @Test
    fun urlConnectionErrorsObservePolicyLossBeforeTheConnectivityCallbackArrives() {
        for (duringBody in listOf(false, true)) {
            val url = URL("https://private.example/file")
            val vpn = network(CountingSockets())
            var route = VpnRoute(true, vpn)
            val failure = IOException("Network disappeared")
            val delegate = object : FakeConnection(url) {
                override fun getResponseCode(): Int {
                    route = VpnRoute(true, null)
                    throw failure
                }
                override fun getInputStream(): InputStream = object : InputStream() {
                    override fun read(): Int {
                        route = VpnRoute(true, null)
                        throw failure
                    }
                }
            }
            doReturn(delegate).`when`(vpn).openConnection(url, Proxy.NO_PROXY)
            val policy = VpnConnectionPolicy({ route }, direct)
            val connection = policy.openConnection(url, null) { it }
            val error = assertThrows(VpnRequiredException::class.java) {
                if (duringBody) connection.inputStream.read() else connection.responseCode
            }
            assertSame(failure, error.cause)
            assertTrue(delegate.disconnected)
        }
    }

    private fun network(sockets: SocketFactory): Network = mock(Network::class.java).also {
        doReturn(sockets).`when`(it).socketFactory
        doReturn(arrayOf(loopback)).`when`(it).getAllByName(anyString())
    }

    private open class FakeConnection(url: URL) : HttpURLConnection(url) {
        var disconnected = false
        override fun connect() {
            connected = true
        }
        override fun disconnect() {
            disconnected = true
        }
        override fun usingProxy() = false
        override fun getInputStream(): InputStream = ByteArrayInputStream("abc".toByteArray())
    }

    private class CountingSockets : SocketFactory() {
        val created = AtomicInteger()
        private val delegate = getDefault()
        override fun createSocket(): Socket {
            created.incrementAndGet()
            return delegate.createSocket()
        }
        override fun createSocket(host: String, port: Int): Socket = delegate.createSocket(host, port)
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = delegate.createSocket(host, port, local, localPort)
        override fun createSocket(address: InetAddress, port: Int): Socket = delegate.createSocket(address, port)
        override fun createSocket(address: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = delegate.createSocket(address, port, local, localPort)
    }

    private class HttpFixture(private val holdBody: Boolean = false, private val reply: String? = null) : AutoCloseable {
        val requests = AtomicInteger()
        val received = AtomicReference<List<String>>(emptyList())
        private val listener = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        private val connection = AtomicReference<Socket?>()
        private val done = CountDownLatch(1)
        val url = "http://media.fixture.test:${listener.localPort}/stream"
        private val worker = Thread({
            try {
                listener.accept().use { socket ->
                    connection.set(socket)
                    socket.soTimeout = 3_000
                    val reader = socket.inputStream.bufferedReader()
                    received.set(generateSequence { reader.readLine()?.takeUnless(String::isEmpty) }.toList())
                    requests.incrementAndGet()
                    val reply = if (holdBody) "Content-Length: 100000\r\n\r\nx" else "Content-Length: 2\r\n\r\nok"
                    socket.outputStream.write((this.reply ?: ("HTTP/1.1 200 OK\r\nConnection: close\r\n" + reply)).toByteArray())
                    socket.outputStream.flush()
                    if (holdBody) done.await(5, TimeUnit.SECONDS)
                }
            } catch (_: IOException) {
                // Policy cancellation and fixture close deliberately break the socket.
            }
        }, "vpn-policy-origin").apply {
            isDaemon = true
            start()
        }
        override fun close() {
            done.countDown()
            listener.close()
            connection.get()?.close()
            worker.join(5_000)
            assertFalse("HTTP fixture must stop", worker.isAlive)
        }
    }
}
