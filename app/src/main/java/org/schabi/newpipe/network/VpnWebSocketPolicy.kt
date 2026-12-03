/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import java.io.IOException
import java.lang.ref.WeakReference
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import org.java_websocket.client.WebSocketClient
import org.schabi.newpipe.extractor.downloader.WebSocketNetworkPolicy

/** Keeps the extractor's two built-in Java-WebSocket clients on the same policy generations. */
object VpnWebSocketPolicy {
    private val hostnameVerifier by lazy { HttpsURLConnection.getDefaultHostnameVerifier() }

    @JvmStatic
    fun install() {
        WebSocketNetworkPolicy.setAdapter { client -> attach(client, VpnNetworkPolicy::socketLease) }
    }

    internal fun attach(
        client: WebSocketClient,
        acquire: (() -> Unit, () -> Unit) -> VpnSocketLease,
        tls: () -> SSLSocketFactory = { SSLContext.getInstance("TLSv1.2").apply { init(null, null, null) }.socketFactory },
        verifier: HostnameVerifier = hostnameVerifier
    ): WebSocketNetworkPolicy.Connection = Connection(client, acquire, tls, verifier).also { connection ->
        client.setSocketFactory(connection.factory)
        client.setDnsResolver { uri -> connection.resolve(uri.host) }
    }

    private class Connection(
        client: WebSocketClient,
        acquire: (() -> Unit, () -> Unit) -> VpnSocketLease,
        private val tls: () -> SSLSocketFactory,
        private val verifier: HostnameVerifier
    ) : WebSocketNetworkPolicy.Connection {
        private val uri: URI = client.uri
        private val client = WeakReference(client)
        private val lock = Any()
        private val sockets = mutableListOf<Socket>()
        private val invalidated = AtomicBoolean()
        private val started = AtomicBoolean()
        private val lease = acquire(::invalidate, ::disconnect)

        val factory: SocketFactory = object : SocketFactory() {
            override fun createSocket(): Socket = open()
            override fun createSocket(host: String, port: Int): Socket = unsupported()
            override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = unsupported()
            override fun createSocket(host: InetAddress, port: Int): Socket = unsupported()
            override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = unsupported()
            private fun unsupported(): Nothing = throw SocketException("Use the WebSocket endpoint's socket factory without arguments")
        }

        fun resolve(host: String): InetAddress {
            check()
            val result = lease.network?.getAllByName(host)?.firstOrNull()
                ?: if (lease.network == null) InetAddress.getByName(host) else throw UnknownHostException(host)
            check()
            return result
        }

        private fun open(): Socket {
            started.set(true)
            check()
            val secure = when (uri.scheme) {
                "wss" -> true
                "ws" -> false
                else -> throw IOException("Unsupported WebSocket scheme")
            }
            val host = uri.host ?: throw IOException("Missing WebSocket host")
            val port = uri.port.takeIf { it >= 0 } ?: if (secure) 443 else 80
            try {
                val network = lease.network
                val raw = track(if (network != null) network.socketFactory.createSocket() else Socket(Proxy.NO_PROXY))
                client.get()?.let {
                    raw.tcpNoDelay = it.isTcpNoDelay
                    raw.reuseAddress = it.isReuseAddr
                }
                val address = resolve(host)
                check()
                raw.connect(InetSocketAddress(address, port))
                check()
                // Java-WebSocket 1.4.1 skips its own TLS layer when a SocketFactory is supplied.
                // Return a connected TLS socket for wss, retaining the original hostname for TLS.
                val result = if (secure) {
                    val socket = track(tls().createSocket(raw, host, port, true)) as? SSLSocket
                        ?: throw SSLException("WebSocket TLS factory returned an insecure socket")
                    socket.startHandshake()
                    check()
                    if (!verifier.verify(host, socket.session)) throw SSLPeerUnverifiedException("WebSocket certificate does not match $host")
                    socket
                } else {
                    raw
                }
                check()
                return result
            } catch (error: IOException) {
                closeSockets()
                try {
                    check()
                } catch (policy: VpnRequiredException) {
                    throw VpnRequiredException(policy.message.orEmpty(), error, policy.retryWithCurrentRoute)
                }
                throw error
            }
        }

        private fun check() {
            if (invalidated.get()) throw VpnRequiredException("This WebSocket was closed; retry using a new connection.")
            lease.check()
            if (invalidated.get()) throw VpnRequiredException("This WebSocket's network policy changed; retry using a new connection.")
        }

        private fun track(socket: Socket): Socket {
            synchronized(lock) {
                if (!invalidated.get()) {
                    sockets.removeAll { it.isClosed }
                    sockets += socket
                    return socket
                }
            }
            runCatching { socket.close() }
            throw VpnRequiredException("This WebSocket's network policy changed; retry using a new connection.")
        }

        private fun invalidate() {
            invalidated.set(true)
            // The raw socket is tracked before DNS/connect, so even a blocked connect is cancelled.
            // Closing it also interrupts a TLS socket layered over that same descriptor.
            closeSockets()
        }

        private fun disconnect() {
            if (started.get()) client.get()?.closeConnection(-1, "Network policy changed")
        }

        override fun isCurrent(): Boolean = !invalidated.get() && lease.isCurrent()

        override fun close() {
            invalidated.set(true)
            started.set(false)
            lease.close()
            closeSockets()
        }

        private fun closeSockets() {
            val closed = synchronized(lock) { sockets.toList().also { sockets.clear() } }
            closed.forEach { runCatching { it.close() } }
        }
    }
}
