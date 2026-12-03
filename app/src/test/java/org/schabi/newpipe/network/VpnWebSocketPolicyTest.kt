/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import android.app.Application
import android.net.Network
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.SocketFactory
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import org.java_websocket.WebSocket
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.handshake.ServerHandshake
import org.java_websocket.server.WebSocketServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.downloader.WebSocketNetworkPolicy
import org.schabi.newpipe.extractor.services.bilibili.BilibiliWebSocketClient
import org.schabi.newpipe.extractor.services.niconico.NicoWebSocketClient

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class VpnWebSocketPolicyTest {
    private val direct = Executor { it.run() }
    private val loopback = InetAddress.getByName("127.0.0.1")

    @After
    fun resetAdapter() {
        WebSocketNetworkPolicy.setAdapter(null)
    }

    @Test
    fun missingVpnRejectsBeforeDnsSocketCreationOrTls() {
        val touches = AtomicInteger()
        val policy = VpnConnectionPolicy({ VpnRoute(true, null) }, direct)
        val prepared = prepared(policy, URI("wss://unresolved.example"), tls = {
            touches.incrementAndGet()
            error("Must not create TLS")
        })
        assertThrows(VpnRequiredException::class.java) { prepared.factory.createSocket() }
        assertFalse(prepared.connection.isCurrent())
        assertEquals(0, touches.get())
    }

    @Test
    fun realWebSocketUsesVpnDnsAndSocketAndClosesWhenVpnIsLost() {
        val sockets = Sockets { Socket() }
        val network = network(sockets)
        val route = AtomicReference(VpnRoute(true, network))
        val policy = VpnConnectionPolicy(route::get, direct)
        EchoServer().use { server ->
            val client = Client(URI("ws://vpn-only.invalid:${server.port}/chat"))
            client.managedConnection = VpnWebSocketPolicy.attach(client, policy::socketLease)
            try {
                assertTrue(client.connectBlocking(3, TimeUnit.SECONDS))
                client.send("hello")
                assertEquals("hello", client.messages.poll(3, TimeUnit.SECONDS))
                verify(network).getAllByName("vpn-only.invalid")
                assertEquals(1, sockets.opened.size)
                route.set(VpnRoute(true, null))
                policy.refresh()
                assertTrue(sockets.opened.single().isClosed)
                assertTrue(client.closed.await(3, TimeUnit.SECONDS))
                assertFalse(client.currentAtClose)
                assertFalse(client.isOpen)
            } finally {
                client.finish()
            }
        }
    }

    @Test
    fun defaultOffStillExchangesMessagesAndEnablingRequirementClosesTheOldRoute() {
        val route = AtomicReference(VpnRoute(false, null))
        val policy = VpnConnectionPolicy(route::get, direct)
        EchoServer().use { server ->
            val client = Client(URI("ws://127.0.0.1:${server.port}/chat"))
            client.managedConnection = VpnWebSocketPolicy.attach(client, policy::socketLease)
            try {
                assertTrue(client.connectBlocking(3, TimeUnit.SECONDS))
                client.send("default route")
                assertEquals("default route", client.messages.poll(3, TimeUnit.SECONDS))
                route.set(VpnRoute(true, null))
                policy.refresh()
                assertTrue(client.closed.await(3, TimeUnit.SECONDS))
                assertFalse(client.currentAtClose)
            } finally {
                client.finish()
            }
        }
    }

    @Test
    fun delayedFactoriesAndPreviouslyClosedFactoriesCannotReviveRetiredRoutes() {
        val sockets = Sockets { FakeSocket() }
        val firstNetwork = network(sockets)
        val route = AtomicReference(VpnRoute(true, firstNetwork))
        val policy = VpnConnectionPolicy(route::get, direct)
        val first = prepared(policy)
        first.factory.createSocket()
        first.connection.close()
        assertThrows(VpnRequiredException::class.java) { first.factory.createSocket() }
        // Both built-in wrappers allocate a new client for ordinary reconnects.
        val sameRouteReconnect = prepared(policy)
        sameRouteReconnect.factory.createSocket()
        sameRouteReconnect.connection.close()
        val delayed = prepared(policy)
        val replacementSockets = Sockets { FakeSocket() }
        val replacement = network(replacementSockets)
        route.set(VpnRoute(true, replacement))
        policy.refresh()
        assertThrows(VpnRequiredException::class.java) { first.factory.createSocket() }
        assertThrows(VpnRequiredException::class.java) { delayed.factory.createSocket() }
        assertEquals(2, sockets.opened.size)
        val fresh = prepared(policy)
        fresh.factory.createSocket()
        assertEquals(1, replacementSockets.opened.size)
        verify(replacement).getAllByName("vpn-only.invalid")
        fresh.connection.close()
    }

    @Test
    fun ordinaryCloseRejectsASocketReturnedLateByTheFactoryBeforeDnsOrConnect() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val raw = FakeSocket()
        val network = network(
            Sockets {
                entered.countDown()
                check(release.await(3, TimeUnit.SECONDS))
                raw
            }
        )
        val policy = VpnConnectionPolicy({ VpnRoute(true, network) }, direct)
        val prepared = prepared(policy)
        val worker = Executors.newSingleThreadExecutor()
        try {
            val result = worker.submit<Throwable?> {
                try {
                    prepared.factory.createSocket()
                    null
                } catch (error: Throwable) {
                    error
                }
            }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            prepared.connection.close()
            release.countDown()
            assertTrue(result.get(3, TimeUnit.SECONDS) is VpnRequiredException)
            assertTrue(raw.isClosed)
            assertEquals(0, raw.connects.get())
            verify(network, never()).getAllByName(anyString())
            assertThrows(VpnRequiredException::class.java) { prepared.factory.createSocket() }
        } finally {
            release.countDown()
            worker.shutdownNow()
        }
    }

    @Test
    fun lossDuringDnsClosesTheTrackedSocketBeforeConnect() {
        val raw = FakeSocket()
        val network = network(Sockets { raw })
        val route = AtomicReference(VpnRoute(true, network))
        val policy = VpnConnectionPolicy(route::get, direct)
        doAnswer {
            route.set(VpnRoute(true, null))
            policy.refresh()
            arrayOf(loopback)
        }.`when`(network).getAllByName(anyString())
        val prepared = prepared(policy)
        assertThrows(VpnRequiredException::class.java) { prepared.factory.createSocket() }
        assertTrue(raw.isClosed)
        assertEquals(0, raw.connects.get())
    }

    @Test
    fun lossDuringConnectClosesItSynchronouslyAndReturnsAPolicyFailure() {
        val entered = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val raw = object : FakeSocket() {
            override fun connect(endpoint: SocketAddress?, timeout: Int) {
                connects.incrementAndGet()
                entered.countDown()
                check(closed.await(3, TimeUnit.SECONDS))
                throw SocketException("closed during connect")
            }
            override fun close() {
                super.close()
                closed.countDown()
            }
        }
        val route = AtomicReference(VpnRoute(true, network(Sockets { raw })))
        val policy = VpnConnectionPolicy(route::get, direct)
        val prepared = prepared(policy)
        val worker = Executors.newSingleThreadExecutor()
        try {
            val result = worker.submit<Throwable?> {
                try {
                    prepared.factory.createSocket()
                    null
                } catch (error: Throwable) {
                    error
                }
            }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            route.set(VpnRoute(true, null))
            policy.refresh()
            assertTrue(raw.isClosed)
            assertTrue(result.get(3, TimeUnit.SECONDS) is VpnRequiredException)
        } finally {
            worker.shutdownNow()
        }
    }

    @Test
    fun wssLayersTlsOnTheBoundSocketAndVerifiesTheOriginalHostnameBeforeUse() {
        val events = mutableListOf<String>()
        val raw = object : FakeSocket() {
            override fun connect(endpoint: SocketAddress?, timeout: Int) {
                events += "connect"
                super.connect(endpoint, timeout)
            }
        }
        val tls = mock(SSLSocket::class.java)
        val session = mock(SSLSession::class.java)
        val factory = mock(SSLSocketFactory::class.java)
        doReturn(session).`when`(tls).session
        doAnswer {
            events += "handshake"
            null
        }.`when`(tls).startHandshake()
        doAnswer {
            events += "layer"
            tls
        }.`when`(factory).createSocket(raw, "secure.example", 443, true)
        val verifier = HostnameVerifier { host, actualSession ->
            assertEquals("secure.example", host)
            assertSame(session, actualSession)
            events += "verify"
            true
        }
        val network = network(Sockets { raw })
        val policy = VpnConnectionPolicy({ VpnRoute(true, network) }, direct)
        val prepared = prepared(policy, URI("wss://secure.example/path"), { factory }, verifier)
        assertSame(tls, prepared.factory.createSocket())
        assertEquals(InetSocketAddress(loopback, 443), raw.endpoint)
        assertEquals(listOf("connect", "layer", "handshake", "verify"), events)
        verify(tls, never()).getOutputStream()
        prepared.connection.close()
        assertTrue(raw.isClosed)
        verify(tls).close()
    }

    @Test
    fun wrongTlsHostnameClosesBothSocketsBeforeApplicationData() {
        val raw = FakeSocket()
        val tls = mock(SSLSocket::class.java)
        val factory = mock(SSLSocketFactory::class.java)
        doReturn(tls).`when`(factory).createSocket(raw, "secure.example", 443, true)
        doReturn(mock(SSLSession::class.java)).`when`(tls).session
        val network = network(Sockets { raw })
        val policy = VpnConnectionPolicy({ VpnRoute(true, network) }, direct)
        val prepared = prepared(policy, URI("wss://secure.example"), { factory }, HostnameVerifier { _, _ -> false })
        assertThrows(SSLPeerUnverifiedException::class.java) { prepared.factory.createSocket() }
        assertTrue(raw.isClosed)
        verify(tls).startHandshake()
        verify(tls).close()
        verify(tls, never()).getOutputStream()
        prepared.connection.close()
    }

    @Test
    fun replacementDuringTlsHandshakeCannotReturnTheOldSecureSocket() {
        val raw = FakeSocket()
        val tls = mock(SSLSocket::class.java)
        val factory = mock(SSLSocketFactory::class.java)
        doReturn(tls).`when`(factory).createSocket(raw, "secure.example", 443, true)
        val route = AtomicReference(VpnRoute(true, network(Sockets { raw })))
        val policy = VpnConnectionPolicy(route::get, direct)
        doAnswer {
            route.set(VpnRoute(true, null))
            policy.refresh()
            null
        }.`when`(tls).startHandshake()
        val verified = AtomicInteger()
        val prepared = prepared(
            policy,
            URI("wss://secure.example"),
            { factory },
            HostnameVerifier { _, _ ->
                verified.incrementAndGet()
                true
            }
        )
        assertThrows(VpnRequiredException::class.java) { prepared.factory.createSocket() }
        assertEquals(0, verified.get())
        assertTrue(raw.isClosed)
        verify(tls).close()
    }

    @Test
    fun builtInAutomaticReconnectHooksPreserveNormalIntentAndStopRetiredAttempts() {
        val route = AtomicReference(VpnRoute(false, null))
        val policy = VpnConnectionPolicy(route::get, direct)
        WebSocketNetworkPolicy.setAdapter { VpnWebSocketPolicy.attach(it, policy::socketLease) }
        val biliRetries = AtomicInteger()
        val bili = object : BilibiliWebSocketClient(1, "fixture") {
            override fun wrappedReconnect() {
                biliRetries.incrementAndGet()
            }
        }.webSocketClient
        val nicoRetries = AtomicInteger()
        val nico = object : NicoWebSocketClient(URI("wss://never-contacted.example"), emptyMap()) {
            override fun wrappedReconnect() {
                nicoRetries.incrementAndGet()
            }
        }.webSocketClient.apply { type = 1 }
        bili.onClose(1006, "ordinary reconnect", true)
        nico.onClose(1006, "ordinary reconnect", true)
        assertEquals(1, biliRetries.get())
        assertEquals(1, nicoRetries.get())
        route.set(VpnRoute(true, null))
        policy.refresh()
        bili.onClose(1006, "retired reconnect", true)
        nico.onClose(1006, "retired reconnect", true)
        assertEquals(1, biliRetries.get())
        assertEquals(1, nicoRetries.get())
    }

    private data class Prepared(val connection: WebSocketNetworkPolicy.Connection, val factory: SocketFactory)

    private fun prepared(
        policy: VpnConnectionPolicy,
        uri: URI = URI("ws://vpn-only.invalid:8080/chat"),
        tls: () -> SSLSocketFactory = { error("Unexpected TLS") },
        verifier: HostnameVerifier = HostnameVerifier { _, _ -> error("Unexpected TLS verification") }
    ): Prepared {
        val client = mock(WebSocketClient::class.java)
        doReturn(uri).`when`(client).uri
        val connection = VpnWebSocketPolicy.attach(client, policy::socketLease, tls, verifier)
        val factory = ArgumentCaptor.forClass(SocketFactory::class.java)
        verify(client).setSocketFactory(factory.capture())
        return Prepared(connection, factory.value)
    }

    private fun network(sockets: SocketFactory): Network = mock(Network::class.java).apply {
        doReturn(sockets).`when`(this).socketFactory
        doReturn(arrayOf(loopback)).`when`(this).getAllByName(anyString())
    }

    private class Sockets(private val create: () -> Socket) : SocketFactory() {
        val opened = mutableListOf<Socket>()
        override fun createSocket(): Socket = create().also(opened::add)
        override fun createSocket(host: String, port: Int): Socket = error("Unexpected overload")
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = error("Unexpected overload")
        override fun createSocket(host: InetAddress, port: Int): Socket = error("Unexpected overload")
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = error("Unexpected overload")
    }

    private open class FakeSocket : Socket() {
        val connects = AtomicInteger()
        var endpoint: SocketAddress? = null

        @Volatile private var closed = false
        override fun connect(endpoint: SocketAddress?, timeout: Int) {
            connects.incrementAndGet()
            this.endpoint = endpoint
        }
        override fun isConnected() = endpoint != null
        override fun isClosed() = closed
        override fun close() {
            closed = true
            super.close()
        }
    }

    private class Client(uri: URI) : WebSocketClient(uri) {
        var managedConnection: WebSocketNetworkPolicy.Connection? = null
        val messages = LinkedBlockingQueue<String>()
        val closed = CountDownLatch(1)

        @Volatile var currentAtClose = true
        override fun onOpen(handshake: ServerHandshake) = Unit
        override fun onMessage(message: String) {
            messages.offer(message)
        }
        override fun onError(error: Exception) = Unit
        override fun onClose(code: Int, reason: String, remote: Boolean) {
            currentAtClose = managedConnection?.isCurrent() == true
            managedConnection?.close()
            closed.countDown()
        }
        fun finish() {
            managedConnection?.close()
            closeConnection(-1, "Test complete")
        }
    }

    private inner class EchoServer : WebSocketServer(InetSocketAddress(loopback, 0), 1), AutoCloseable {
        private val ready = CountDownLatch(1)
        init {
            connectionLostTimeout = 0
            start()
            check(ready.await(3, TimeUnit.SECONDS))
        }
        override fun onStart() {
            ready.countDown()
        }
        override fun onOpen(connection: WebSocket, handshake: ClientHandshake) = Unit
        override fun onClose(connection: WebSocket, code: Int, reason: String, remote: Boolean) = Unit
        override fun onMessage(connection: WebSocket, message: String) {
            connection.send(message)
        }
        override fun onError(connection: WebSocket?, error: Exception) = Unit
        override fun close() {
            stop(1000)
        }
    }
}
