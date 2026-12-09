/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.preference.PreferenceManager
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.URL
import java.util.IdentityHashMap
import java.util.WeakHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer

/** Device-wide opt-in policy for built-in internet clients; local media never uses this path. */
object VpnNetworkPolicy {
    const val PREFERENCE = "require_vpn_for_internet"
    private val listeners = CopyOnWriteArraySet<Runnable>()
    private val main by lazy { Handler(Looper.getMainLooper()) }

    @Volatile private var context: Context? = null

    @Volatile private var preferences: SharedPreferences? = null

    @Volatile private var connectivity: ConnectivityManager? = null
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == PREFERENCE || key == null) refresh()
    }
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refresh()
        override fun onLost(network: Network) = refresh()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = refresh()
    }
    private val policy = VpnConnectionPolicy(::readRoute) {
        // Recheck state on delivery: a queued loss notification must not pause a newer connection.
        main.post {
            VpnWebWorkers.update(isRequired())
            listeners.forEach { it.run() }
        }
    }

    @JvmStatic
    @Synchronized
    fun install(app: Context) {
        if (context != null) return
        context = app.applicationContext
        preferences = PreferenceManager.getDefaultSharedPreferences(app.applicationContext).also {
            it.registerOnSharedPreferenceChangeListener(preferenceListener)
        }
        connectivity = app.getSystemService(ConnectivityManager::class.java)
        // Request callbacks include VPNs on Android 6; newer versions observe the app's default.
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                connectivity?.registerDefaultNetworkCallback(callback)
            } else {
                connectivity?.registerNetworkCallback(
                    NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(),
                    callback
                )
            }
        }
        refresh()
        VpnWebWorkers.update(isRequired())
    }

    @JvmStatic
    fun isRequired(): Boolean = preferences?.getBoolean(PREFERENCE, false) == true

    @JvmStatic
    fun isBlocked(): Boolean = policy.current().let { it.required && it.network == null }

    @JvmStatic
    fun refresh() = policy.refresh()

    @JvmStatic
    fun observe(listener: Runnable): Registration {
        listeners.add(listener)
        return Registration { listeners.remove(listener) }
    }

    class Registration(private val unregister: () -> Unit) : AutoCloseable {
        override fun close() = unregister()
    }

    @JvmStatic
    fun client(base: OkHttpClient): OkHttpClient = policy.client(base)

    @JvmStatic
    fun retireClient(base: OkHttpClient) = policy.retireClient(base)

    internal fun socketLease(invalidate: () -> Unit, disconnect: () -> Unit): VpnSocketLease = policy.socketLease(invalidate, disconnect)

    /** Select a fresh route for every redirect; no general localhost/LAN escape for internet URLs. */
    @JvmStatic
    @Throws(IOException::class)
    fun openConnection(url: URL, proxy: Proxy?): HttpURLConnection = policy.openConnection(url, proxy) { connection ->
        context?.let { LegacyTlsCompat.configure(it, connection) } ?: connection
    }

    /** Keep VPN-compatible alternatives in their original priority order. */
    @JvmStatic
    @Throws(IOException::class)
    fun compatibleProxies(proxies: List<Proxy>): List<Proxy> = compatibleProxyRoutes(proxies, isRequired())

    @JvmStatic
    @Throws(IOException::class)
    fun openObservedConnection(
        url: URL,
        proxy: Proxy,
        observer: java.util.function.Consumer<IOException>
    ): HttpURLConnection = policy.openObservedConnection(url, proxy, observer::accept) { connection ->
        context?.let { LegacyTlsCompat.configure(it, connection) } ?: connection
    }

    private fun readRoute(): VpnRoute = routeFor(connectivity, isRequired())

    internal fun routeFor(manager: ConnectivityManager?, required: Boolean): VpnRoute {
        if (!required) return VpnRoute(false, null)
        if (manager == null) return VpnRoute(true, null)
        val vpn = runCatching {
            val network = manager.activeNetwork ?: return@runCatching null
            val capabilities = manager.getNetworkCapabilities(network) ?: return@runCatching null
            network.takeIf {
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
        }.getOrNull()
        return VpnRoute(true, vpn)
    }
}

/** SOCKS sockets cannot be bound to the required VPN. Never invent an alternate route. */
internal fun compatibleProxyRoutes(proxies: List<Proxy>, required: Boolean): List<Proxy> {
    if (!required || proxies.none { it.type() == Proxy.Type.SOCKS }) return proxies
    return proxies.filterNot { it.type() == Proxy.Type.SOCKS }.also {
        if (it.isEmpty()) {
            throw VpnRequiredException(
                "No VPN-compatible proxy route. Select an HTTP proxy.",
                retryWithCurrentRoute = false
            )
        }
    }
}

internal data class VpnRoute(val required: Boolean, val network: Network?)

class VpnRequiredException(
    message: String = "Connect a VPN that includes WizeStream, or turn off Require VPN in Network settings.",
    cause: Throwable? = null,
    val retryWithCurrentRoute: Boolean = true
) : IOException(message, cause)

/** Socket clients register before connecting and can only reuse a lease in its original generation. */
internal interface VpnSocketLease : AutoCloseable {
    val network: Network?
    fun check()
    fun isCurrent(): Boolean
    fun invalidate()
    fun disconnect()
}

/** Separate generations prevent pooled sockets or delayed calls from reviving a retired route. */
internal class VpnConnectionPolicy(
    private val readRoute: () -> VpnRoute,
    private val retire: Executor = Executors.newSingleThreadExecutor { Thread(it, "vpn-connection-close").apply { isDaemon = true } },
    private val changed: () -> Unit = {}
) {
    private val lock = Any()
    private var route = VpnRoute(false, null)
    private var generation = 0L
    private val clients = IdentityHashMap<OkHttpClient, OkHttpClient>()
    private val calls = WeakHashMap<Call, Unit>()
    private val connections = WeakHashMap<VpnHttpConnection, Unit>()
    private val socketLeases = WeakHashMap<VpnSocketLease, Unit>()

    fun current(): VpnRoute {
        refresh()
        return synchronized(lock) { route }
    }

    fun refresh() {
        val next = readRoute()
        val oldClients: List<OkHttpClient>
        val oldConnections: List<VpnHttpConnection>
        val oldCalls: List<Call>
        val oldSockets: List<VpnSocketLease>
        synchronized(lock) {
            if (next == route) return
            route = next
            generation++
            oldClients = clients.values.toList()
            oldConnections = connections.keys.toList()
            oldCalls = calls.keys.toList()
            oldSockets = socketLeases.keys.toList()
            clients.clear()
            connections.clear()
            calls.clear()
            socketLeases.clear()
        }
        // Invalidate before closing off-thread. No old request can start or reuse its pool now.
        oldClients.forEach { it.dispatcher.cancelAll() }
        oldCalls.forEach { it.cancel() }
        oldConnections.forEach { it.invalidate() }
        oldSockets.forEach { it.invalidate() }
        retire.execute {
            oldClients.forEach { it.connectionPool.evictAll() }
            oldConnections.forEach { it.disconnect() }
            oldSockets.forEach { it.disconnect() }
        }
        changed()
    }

    /** Proxy refresh keeps accepted calls alive, but retires their idle pooled routes. */
    fun retireClient(base: OkHttpClient) {
        val old = synchronized(lock) { clients.remove(base) } ?: return
        if (old.connectionPool !== base.connectionPool) retire.execute { old.connectionPool.evictAll() }
    }

    fun socketLease(invalidate: () -> Unit, disconnect: () -> Unit): VpnSocketLease {
        refresh()
        return synchronized(lock) {
            val lease = Lease(generation, route)
            object : VpnSocketLease {
                private val invalidated = AtomicBoolean()
                override val network: Network? get() = lease.route.network

                override fun check() {
                    lease.check()
                    synchronized(lock) {
                        lease.verify()
                        if (invalidated.get()) throw VpnRequiredException("This socket's network policy changed; retry using a new connection.")
                        // Closed clients cannot revive this lease. Built-in reconnects allocate
                        // a new WebSocket client and capture a fresh policy generation.
                        socketLeases[this] = Unit
                    }
                }

                override fun isCurrent(): Boolean = !invalidated.get() && runCatching { lease.verify() }.isSuccess

                override fun invalidate() {
                    if (invalidated.compareAndSet(false, true)) invalidate.invoke()
                }

                override fun disconnect() = disconnect.invoke()

                override fun close() {
                    synchronized(lock) {
                        invalidated.set(true)
                        socketLeases.remove(this)
                    }
                }
            }.also { socketLeases[it] = Unit }
        }
    }

    fun client(base: OkHttpClient): OkHttpClient {
        refresh()
        synchronized(lock) {
            return clients.getOrPut(base) {
                val lease = Lease(generation, route)
                val guard = Interceptor { chain ->
                    lease.check()
                    lease.checkProxy(base.proxy)
                    val response = chain.proceed(chain.request())
                    try {
                        lease.check()
                        response
                    } catch (error: IOException) {
                        response.close()
                        throw error
                    }
                }
                base.newBuilder().apply {
                    if (lease.route.required) {
                        connectionPool(ConnectionPool())
                        dispatcher(Dispatcher())
                    }
                    val guardIndex = if (interceptors().firstOrNull() is ProxyConnectionGeneration) 1 else 0
                    interceptors().add(
                        guardIndex,
                        VpnRequestInterceptor { chain ->
                            lease.check()
                            lease.checkProxy(base.proxy)
                            val call = chain.call()
                            synchronized(lock) {
                                lease.verify()
                                calls[call] = Unit
                            }
                            try {
                                val response = chain.proceed(chain.request())
                                lease.check()
                                val body = response.body
                                response.newBuilder().body(object : ResponseBody() {
                                    private val guarded = object : ForwardingSource(body.source()) {
                                        override fun read(sink: okio.Buffer, byteCount: Long): Long {
                                            lease.verify()
                                            try {
                                                return super.read(sink, byteCount).also {
                                                    lease.verify()
                                                    if (it == -1L) synchronized(lock) { calls.remove(call) }
                                                }
                                            } catch (error: IOException) {
                                                throw lease.translate(error)
                                            }
                                        }
                                        override fun close() {
                                            try {
                                                super.close()
                                            } finally {
                                                synchronized(lock) { calls.remove(call) }
                                            }
                                        }
                                    }.buffer()
                                    override fun contentType() = body.contentType()
                                    override fun contentLength() = body.contentLength()
                                    override fun source(): BufferedSource = guarded
                                }).build()
                            } catch (error: Throwable) {
                                call.cancel()
                                synchronized(lock) { calls.remove(call) }
                                throw if (error is IOException) lease.translate(error) else error
                            }
                        }
                    )
                    networkInterceptors().add(0, VpnRequestInterceptor(guard::intercept))
                    dns { host ->
                        lease.check()
                        val resolved = lease.route.network?.getAllByName(host)?.toList() ?: base.dns.lookup(host)
                        lease.check()
                        resolved
                    }
                    lease.route.network?.let { socketFactory(it.socketFactory) }
                    // OkHttp creates SOCKS sockets outside SocketFactory, which would defeat binding.
                    proxySelector(object : ProxySelector() {
                        override fun select(uri: URI): List<Proxy> {
                            lease.check()
                            return compatibleProxyRoutes(base.proxySelector.select(uri), lease.route.required)
                        }
                        override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) {
                            base.proxySelector.connectFailed(uri, address, error)
                        }
                    })
                }.build()
            }
        }
    }

    fun openConnection(url: URL, proxy: Proxy?, configure: (HttpURLConnection) -> HttpURLConnection): HttpURLConnection = openObservedConnection(url, proxy, {}, configure)

    fun openObservedConnection(
        url: URL,
        proxy: Proxy?,
        observer: (IOException) -> Unit,
        configure: (HttpURLConnection) -> HttpURLConnection
    ): HttpURLConnection {
        refresh()
        val lease = synchronized(lock) { Lease(generation, route) }
        lease.check()
        lease.checkProxy(proxy)
        val connection = try {
            configure(
                when {
                    lease.route.network != null -> lease.route.network.openConnection(url, proxy ?: Proxy.NO_PROXY)
                    proxy != null -> url.openConnection(proxy)
                    else -> url.openConnection()
                } as HttpURLConnection
            )
        } catch (error: IOException) {
            val translated = lease.translate(error)
            if (translated !is VpnRequiredException) observer(translated)
            throw translated
        }
        val guarded = VpnHttpConnection(connection, lease::check, lease::verify, observer) { closed ->
            synchronized(lock) { connections.remove(closed) }
        }
        synchronized(lock) { connections[guarded] = Unit }
        try {
            lease.check()
        } catch (error: IOException) {
            guarded.disconnect()
            throw error
        }
        return if (connection is HttpsURLConnection) VpnHttpsConnection(guarded, connection) else guarded
    }

    private inner class Lease(val epoch: Long, val route: VpnRoute) {
        fun check() {
            refresh()
            verify()
        }
        fun verify() {
            synchronized(lock) {
                if (this@VpnConnectionPolicy.route.required && this@VpnConnectionPolicy.route.network == null) throw VpnRequiredException()
                if (epoch != generation) throw VpnRequiredException("Network policy changed; retry using the current connection.")
            }
        }
        fun checkProxy(proxy: Proxy?) {
            if (route.required && proxy?.type() == Proxy.Type.SOCKS) throw VpnRequiredException(SOCKS_MESSAGE, retryWithCurrentRoute = false)
        }

        fun translate(error: IOException): IOException = try {
            check()
            error
        } catch (policy: VpnRequiredException) {
            VpnRequiredException(policy.message.orEmpty(), error, policy.retryWithCurrentRoute)
        }
    }

    companion object {
        private const val SOCKS_MESSAGE = "SOCKS cannot be bound to the VPN by this client. Use an HTTP proxy or disable the app proxy while Require VPN is on."
    }
}

/** Preserved when a plugin download deliberately strips service-specific headers/interceptors. */
internal class VpnRequestInterceptor(private val intercept: (Interceptor.Chain) -> okhttp3.Response) : Interceptor {
    override fun intercept(chain: Interceptor.Chain) = intercept.invoke(chain)
}
