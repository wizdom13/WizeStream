/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package org.schabi.newpipe.network

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Looper
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.TestScheduler
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.Authenticator
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Call
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.internal.connection.ConnectionListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.util.InfoCache

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class ProxyConnectionRefreshTest {
    @Test
    fun preferenceRefreshRetiresCachedRoutesBeforeHeldSocketCleanupRuns() {
        val application = RuntimeEnvironment.getApplication()
        val context = IsolatedContext(application)
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val originalDownloader = DownloaderImpl.getInstance()
        // getDefault is a JVM API, so reflect it rather than adding an Android API requirement.
        val originalAuthenticator = Authenticator::class.java.getMethod("getDefault").invoke(null) as Authenticator?
        val originalScheduler = RxJavaPlugins.getIoSchedulerHandler()
        val cleanup = TestScheduler()
        val selector = newSelector(context)
        val closedOn = AtomicReference<Thread?>()
        val closedSocket = AtomicReference<Socket?>()
        val attemptedProxies = CopyOnWriteArrayList<Proxy>()
        val pool = ConnectionPool(
            5,
            5,
            TimeUnit.MINUTES,
            object : ConnectionListener() {
                override fun connectionClosed(connection: Connection) {
                    closedSocket.set(connection.socket())
                    closedOn.set(Thread.currentThread())
                }
            }
        )
        val downloader = DownloaderImpl.init(
            OkHttpClient.Builder()
                .proxySelector(selector)
                .proxyAuthenticator(selector.okHttpAuthenticator)
                .connectionPool(pool)
                .dns { listOf(InetAddress.getByName("127.0.0.1")) }
                .connectTimeout(500, TimeUnit.MILLISECONDS)
                .callTimeout(2, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    chain.proceed(chain.request().newBuilder().header("X-Service-Only", "private").build())
                }
                .eventListener(object : EventListener() {
                    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
                        attemptedProxies += proxy
                    }
                })
        )
        val retainedClient = downloader.client
        RxJavaPlugins.setIoSchedulerHandler { cleanup }
        try {
            PersistentHttpServer().use { origin ->
                val request = Request.Builder().url(origin.url).build()
                // This factory is retained by Coil, but its new calls must use the latest client.
                val imageCalls = DownloaderCallFactory
                imageCalls.newCall(request).execute().use { assertEquals("ok", it.body!!.string()) }
                val pluginClient = PluginManager.downloadClient()
                pluginClient.newCall(request).execute().use { assertEquals("ok", it.body!!.string()) }
                assertTrue(origin.requests[0].any { it == "X-Service-Only: private" })
                assertFalse(origin.requests[1].any { it.startsWith("X-Service-Only:") })
                assertEquals(1, pool.idleConnectionCount())

                val timeoutClient = retainedClient.newBuilder().callTimeout(1, TimeUnit.SECONDS).build()
                val queuedCall = retainedClient.newCall(request)
                val cache = InfoCache.getInstance()
                cache.clearCache()
                cache.putInfo(0, origin.url, StreamInfo(0, "fixture", origin.url, "Fixture"), InfoCache.Type.STREAM)
                assertEquals(1L, cache.size)
                val closedProxyPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

                assertSame(Looper.getMainLooper().thread, Thread.currentThread())
                assertTrue(
                    preferences.edit()
                        .putString(context.getString(R.string.proxy_host_key), "127.0.0.1")
                        .putString(context.getString(R.string.proxy_port_key), closedProxyPort.toString())
                        .putString(context.getString(R.string.proxy_mode_key), context.getString(R.string.proxy_mode_http_value))
                        .commit()
                )
                shadowOf(Looper.getMainLooper()).idle()

                val configuredProxy = selector.select(URI.create(origin.url)).single()
                assertEquals(Proxy.Type.HTTP, configuredProxy.type())
                assertEquals(closedProxyPort, (configuredProxy.address() as InetSocketAddress).port)
                assertEquals(0L, cache.size)
                val currentClient = downloader.client
                assertNotSame(retainedClient, currentClient)
                assertNotSame(pool, currentClient.connectionPool)
                assertSame(retainedClient.sslSocketFactory, currentClient.sslSocketFactory)
                assertSame(retainedClient.hostnameVerifier, currentClient.hostnameVerifier)
                assertSame(retainedClient.proxyAuthenticator, currentClient.proxyAuthenticator)
                assertSame(retainedClient.cookieJar, currentClient.cookieJar)
                assertEquals(retainedClient.callTimeoutMillis, currentClient.callTimeoutMillis)
                assertEquals(retainedClient.readTimeoutMillis, currentClient.readTimeoutMillis)
                assertEquals(retainedClient.followRedirects, currentClient.followRedirects)
                assertEquals(retainedClient.followSslRedirects, currentClient.followSslRedirects)
                assertTrue(currentClient.interceptors.first() is ProxyConnectionGeneration)
                assertEquals(1, currentClient.interceptors.count { it is ProxyConnectionGeneration })

                // The cleanup worker is deliberately held: old sockets remain pooled right now.
                assertEquals(1, pool.idleConnectionCount())
                assertNull(closedOn.get())
                for (call in listOf(
                    queuedCall,
                    retainedClient.newCall(request),
                    timeoutClient.newCall(request),
                    pluginClient.newCall(request)
                )) {
                    val error = assertThrows(IOException::class.java) { call.execute().close() }
                    assertTrue(error.message.orEmpty().startsWith("Proxy settings changed"))
                }
                assertThrows(IOException::class.java) { imageCalls.newCall(request).execute().close() }
                assertEquals(configuredProxy, attemptedProxies.last())
                assertEquals(2, origin.requests.size)

                runOffMain { cleanup.triggerActions() }
                assertEquals(0, pool.connectionCount())
                assertTrue(closedSocket.get()!!.isClosed)
                assertNotSame(Looper.getMainLooper().thread, closedOn.get())
            }
        } finally {
            unregister(selector, preferences)
            runOffMain {
                cleanup.triggerActions()
                pool.evictAll()
                downloader.client.connectionPool.evictAll()
            }
            RxJavaPlugins.setIoSchedulerHandler(originalScheduler)
            DownloaderImpl::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, originalDownloader)
            Authenticator.setDefault(originalAuthenticator)
            InfoCache.getInstance().clearCache()
            preferences.edit().clear().commit()
            context.directory.deleteRecursively()
        }
    }

    private class IsolatedContext(base: Context) : ContextWrapper(base) {
        private val prefix = "proxy-refresh-${System.nanoTime()}"
        val directory = File(base.cacheDir, prefix).apply { check(mkdirs()) }

        override fun getApplicationContext(): Context = this

        override fun getNoBackupFilesDir(): File = directory

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences("$prefix-$name", mode)
    }

    private class PersistentHttpServer : Closeable {
        val requests = CopyOnWriteArrayList<List<String>>()
        private val listener = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        private val connection = AtomicReference<Socket?>()
        val url = "http://media.fixture.test:${listener.localPort}/stream"
        private val worker = Thread({
            try {
                listener.accept().use { socket ->
                    connection.set(socket)
                    socket.soTimeout = 5_000
                    val reader = socket.inputStream.bufferedReader(Charsets.ISO_8859_1)
                    while (true) {
                        val lines = mutableListOf(reader.readLine() ?: return@Thread)
                        while (true) {
                            val line = reader.readLine() ?: return@Thread
                            if (line.isEmpty()) break
                            lines += line
                        }
                        requests += lines
                        socket.outputStream.write(
                            "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: keep-alive\r\n\r\nok"
                                .toByteArray(Charsets.ISO_8859_1)
                        )
                        socket.outputStream.flush()
                    }
                }
            } catch (_: IOException) {
                // Closing the test listener or client ends the persistent connection.
            }
        }, "proxy-refresh-origin").apply {
            isDaemon = true
            start()
        }

        override fun close() {
            listener.close()
            connection.get()?.close()
            worker.join(5_000)
            assertFalse("HTTP fixture must stop", worker.isAlive)
        }
    }

    private fun newSelector(context: Context): AppProxySelector = AppProxySelector::class.java.getDeclaredConstructor(
        Context::class.java,
        ProxySelector::class.java
    ).apply { isAccessible = true }.newInstance(
        context,
        object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> = listOf(Proxy.NO_PROXY)

            override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) = Unit
        }
    )

    private fun unregister(selector: AppProxySelector, preferences: SharedPreferences) {
        val listener = AppProxySelector::class.java.getDeclaredField("preferenceListener").apply {
            isAccessible = true
        }.get(selector) as SharedPreferences.OnSharedPreferenceChangeListener
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
    }

    private fun runOffMain(action: () -> Unit) {
        val failure = AtomicReference<Throwable?>()
        val worker = Thread({
            try {
                action()
            } catch (error: Throwable) {
                failure.set(error)
            }
        }, "proxy-refresh-cleanup-test").apply { start() }
        worker.join(5_000)
        assertFalse("Connection cleanup must complete", worker.isAlive)
        failure.get()?.let { throw AssertionError("Connection cleanup failed", it) }
    }
}
