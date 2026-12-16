/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import androidx.media3.datasource.DataSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A host-owned exchange for one approved plugin generation. No application downloader,
 * cookies, account credentials, redirects or persistent caches are inherited. One explicitly
 * approved named plugin login cookie may be attached by the host at its exact origin.
 *
 * Not registered with installed plugins yet. The host must provide a current route
 * admission function, and retire this exchange on profile, package or network-policy changes.
 * Proxied and VPN-bound exchanges require a separately qualified transport.
 */
internal class PluginSandboxNetworkExchange(
    private val policy: PluginSandboxBrokerPolicy,
    private val generation: Long,
    private val directRouteAllowed: (URI) -> Boolean,
    private val login: PluginSandboxLoginCredential? = null,
    private val lookup: (String) -> List<InetAddress> = { Dns.SYSTEM.lookup(it) }
) : AutoCloseable {
    data class Result(val status: Int, val body: ByteArray)

    private val lock = Any()
    private val calls = mutableSetOf<Call>()
    private val mediaCalls = mutableSetOf<Call>()

    @Volatile
    private var closed = false

    private val client = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .authenticator(Authenticator.NONE)
        .proxyAuthenticator(Authenticator.NONE)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            if (!policy.allowsNetwork(request.method, url) || !directRouteAllowed(URI(url))) {
                throw IOException("Plugin network route retired")
            }
            val authenticated = request.newBuilder().removeHeader("Cookie").removeHeader("Authorization")
                .apply { login?.headerFor(url)?.let { header("Cookie", it) } }
                .build()
            chain.proceed(authenticated)
        }
        .callTimeout(10, TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .proxySelector(object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> {
                if (!directRouteAllowed(uri)) throw IOException("Plugin network route unavailable")
                return listOf(Proxy.NO_PROXY)
            }

            override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) = Unit
        })
        .dns { host ->
            val addresses = lookup(host)
            if (addresses.isEmpty() || addresses.any { !isPublicIpv4(it) }) {
                throw UnknownHostException("Plugin network destination unavailable")
            }
            addresses
        }
        .build()

    // Same credential isolation, DNS admission, network interceptors and redirect policy;
    // media must stream instead of materializing the extractor's bounded response body.
    private val mediaClient by lazy {
        client.newBuilder().callTimeout(0, TimeUnit.MILLISECONDS)
            .readTimeout(10, TimeUnit.SECONDS).build()
    }

    internal fun mediaFactory(): DataSource.Factory = PluginSandboxMediaTransport.factory(
        ::allowsMediaRequest,
        ::newMediaCall,
        ::releaseMediaCall,
        retired = { closed }
    )

    private fun allowsMediaRequest(method: String, url: String): Boolean = synchronized(lock) {
        !closed && policy.allowsNetwork(method, url) && directRouteAllowed(URI(url))
    }

    private fun newMediaCall(request: Request): Call = synchronized(lock) {
        checkCurrent()
        if (!allowsMediaRequest(request.method, request.url.toString()) || mediaCalls.size >= MAX_MEDIA_CALLS) {
            throw IOException("Plugin media route denied or busy")
        }
        val clean = request.newBuilder()
            .removeHeader("Cookie")
            .removeHeader("Authorization")
            .removeHeader("Proxy-Authorization")
            .build()
        mediaClient.newCall(clean).also { mediaCalls.add(it) }
    }

    private fun releaseMediaCall(call: Call) {
        synchronized(lock) { mediaCalls.remove(call) }
        call.cancel()
    }

    /** Bounded read-only exchange. Redirect targets must be separately admitted by the host. */
    @Throws(IOException::class)
    fun execute(method: String, url: String): Result {
        if (!policy.allowsNetwork(method, url) || !directRouteAllowed(URI(url))) {
            throw IOException("Plugin network request denied")
        }
        val request = Request.Builder().url(url).method(method, null).build()
        val call = synchronized(lock) {
            checkCurrent()
            if (calls.size >= MAX_IN_FLIGHT) throw IOException("Plugin network busy")
            client.newCall(request).also { calls.add(it) }
        }
        try {
            return call.execute().use { response ->
                // Never return a redirect or authenticate an HTTP challenge on the host's behalf.
                if (response.code in 300..399 || response.code == 401 || response.code == 407) {
                    throw IOException("Plugin network response requires unsupported handling")
                }
                val body = response.body
                if (body.contentLength() > MAX_BODY_BYTES) throw IOException("Plugin response too large")
                val bytes = readBounded(body.byteStream())
                synchronized(lock) { checkCurrent() }
                if (!directRouteAllowed(URI(url))) throw IOException("Plugin network route retired")
                Result(response.code, bytes)
            }
        } finally {
            synchronized(lock) { calls.remove(call) }
        }
    }

    private fun checkCurrent() {
        if (closed || !policy.allowsResponse(generation)) throw IOException("Plugin network session retired")
    }

    override fun close() {
        val pending = synchronized(lock) {
            closed = true
            policy.revoke()
            (calls + mediaCalls).toList().also { mediaCalls.clear() }
        }
        pending.forEach(Call::cancel)
        client.connectionPool.evictAll()
    }

    companion object {
        private const val MAX_IN_FLIGHT = 2
        private const val MAX_MEDIA_CALLS = 8
        internal const val MAX_BODY_BYTES = 128 * 1024

        internal fun readBounded(input: InputStream): ByteArray {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer, 0, minOf(buffer.size, MAX_BODY_BYTES - output.size() + 1))
                if (count < 0) return output.toByteArray()
                if (count == 0 || count > MAX_BODY_BYTES - output.size()) {
                    throw IOException("Invalid or oversized plugin response")
                }
                output.write(buffer, 0, count)
            }
        }

        /**
         * Conservative first transport: reject IPv6 and special-use IPv4, including mixed
         * DNS answers, rather than permit a resolver to choose a non-public address.
         */
        internal fun isPublicIpv4(address: InetAddress): Boolean {
            if (address !is Inet4Address || address.isAnyLocalAddress || address.isLoopbackAddress ||
                address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress
            ) {
                return false
            }
            val octets = address.address.map { it.toInt() and 255 }
            val (a, b, c) = octets
            return a in 1..223 && a != 10 && a != 127 &&
                !(a == 100 && b in 64..127) &&
                !(a == 169 && b == 254) &&
                !(a == 172 && b in 16..31) &&
                !(a == 192 && (b == 168 || b == 0 && c in setOf(0, 2) || b == 88 && c == 99)) &&
                !(a == 198 && (b in 18..19 || b == 51 && c == 100)) &&
                !(a == 203 && b == 0 && c == 113)
        }
    }
}
