/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package org.schabi.newpipe.network

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Looper
import android.os.StrictMode
import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.internal.connection.ConnectionListener
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERBitString
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.Extensions
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x509.Time
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.R

/** Uses the platform's SSL socket close path, including Conscrypt on API 23 and 35. */
@RunWith(AndroidJUnit4::class)
class ProxyConnectionRefreshInstrumentedTest {
    @Test
    fun mainThreadPreferenceChangeClosesIdleTlsSocketOffMain() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val application = instrumentation.targetContext.applicationContext
        // Restore the app authenticator afterward without relying on JVM-only getDefault().
        AppProxySelector.install(application)
        val context = IsolatedContext(application)
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val originalDownloader = DownloaderImpl.getInstance()
        val selector = AppProxySelector::class.java.getDeclaredConstructor(
            Context::class.java,
            ProxySelector::class.java
        ).apply { isAccessible = true }.newInstance(
            context,
            object : ProxySelector() {
                override fun select(uri: URI): List<Proxy> = listOf(Proxy.NO_PROXY)

                override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) = Unit
            }
        )
        val closed = CountDownLatch(1)
        val closeThread = AtomicReference<Thread?>()
        val closedConnection = AtomicReference<Connection?>()
        val pool = ConnectionPool(
            5,
            5,
            TimeUnit.MINUTES,
            object : ConnectionListener() {
                override fun connectionClosed(connection: Connection) {
                    closedConnection.set(connection)
                    closeThread.set(Thread.currentThread())
                    closed.countDown()
                }
            }
        )
        val identity = Identity.create()
        val trustManager = identity.trustManager()
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }
        val downloader = DownloaderImpl.init(
            OkHttpClient.Builder()
                .proxySelector(selector)
                .proxyAuthenticator(selector.okHttpAuthenticator)
                .connectionPool(pool)
                .sslSocketFactory(tls.socketFactory, trustManager)
                .protocols(listOf(Protocol.HTTP_1_1))
                .dns { listOf(InetAddress.getByName("127.0.0.1")) }
                .connectTimeout(5, TimeUnit.SECONDS)
                .callTimeout(10, TimeUnit.SECONDS)
        )
        try {
            LocalTlsServer(identity).use { origin ->
                val previousClient = downloader.client
                previousClient.newCall(Request.Builder().url(origin.url).build()).execute().use {
                    assertEquals("ok", it.body!!.string())
                }
                assertEquals(1, pool.idleConnectionCount())
                instrumentation.runOnMainSync {
                    val previousPolicy = StrictMode.getThreadPolicy()
                    StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectNetwork().penaltyDeathOnNetwork().build())
                    try {
                        // A changed host while disabled still invokes the actual proxy listener.
                        assertTrue(preferences.edit().putString(context.getString(R.string.proxy_host_key), "proxy.fixture.test").commit())
                        assertNotSame(previousClient, downloader.client)
                        assertNotSame(pool, downloader.client.connectionPool)
                    } finally {
                        StrictMode.setThreadPolicy(previousPolicy)
                    }
                }
                assertTrue("Idle TLS socket must be closed", closed.await(10, TimeUnit.SECONDS))
                assertNotSame(Looper.getMainLooper().thread, closeThread.get())
                assertTrue(closedConnection.get()!!.socket() is SSLSocket)
                assertTrue(closedConnection.get()!!.socket().isClosed)
                assertEquals(0, pool.connectionCount())
                assertTrue("TLS origin must observe the client closing", origin.clientClosed.await(5, TimeUnit.SECONDS))
            }
        } finally {
            val listener = AppProxySelector::class.java.getDeclaredField("preferenceListener").apply {
                isAccessible = true
            }.get(selector) as SharedPreferences.OnSharedPreferenceChangeListener
            preferences.unregisterOnSharedPreferenceChangeListener(listener)
            // Instrumentation cleanup is already off the application main thread.
            pool.evictAll()
            downloader.client.connectionPool.evictAll()
            DownloaderImpl::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, originalDownloader)
            AppProxySelector.install(application)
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

    private class LocalTlsServer(identity: Identity) : Closeable {
        val clientClosed = CountDownLatch(1)
        private val connection = AtomicReference<SSLSocket?>()
        private val listener = (
            identity.serverContext().serverSocketFactory.createServerSocket(
                0,
                1,
                InetAddress.getByName("127.0.0.1")
            ) as SSLServerSocket
            ).apply {
            soTimeout = 10_000
            enabledProtocols = supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
        }
        val url = "https://localhost:${listener.localPort}/stream"
        private val worker = Thread({
            try {
                (listener.accept() as SSLSocket).use { socket ->
                    connection.set(socket)
                    socket.soTimeout = 10_000
                    socket.startHandshake()
                    val reader = socket.inputStream.bufferedReader(Charsets.ISO_8859_1)
                    while (true) {
                        val line = reader.readLine() ?: return@Thread
                        if (line.isEmpty()) break
                    }
                    socket.outputStream.write(
                        "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: keep-alive\r\n\r\nok"
                            .toByteArray(Charsets.ISO_8859_1)
                    )
                    socket.outputStream.flush()
                    if (reader.readLine() == null) clientClosed.countDown()
                }
            } catch (_: IOException) {
                // Fixture shutdown may close a socket after a failed assertion.
            }
        }, "proxy-refresh-tls-origin").apply {
            isDaemon = true
            start()
        }

        override fun close() {
            listener.close()
            connection.get()?.close()
            worker.join(5_000)
            assertFalse("TLS fixture must stop", worker.isAlive)
        }
    }

    private data class Identity(val keys: KeyPair, val certificate: X509Certificate) {
        fun serverContext(): SSLContext {
            val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setKeyEntry("server", keys.private, CharArray(0), arrayOf(certificate))
            }
            val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                init(keyStore, CharArray(0))
            }
            return SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
        }

        fun trustManager(): X509TrustManager {
            val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setCertificateEntry("test-anchor", certificate)
            }
            return TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                init(keyStore)
            }.trustManagers.filterIsInstance<X509TrustManager>().single()
        }

        companion object {
            fun create(): Identity {
                val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
                val algorithm = AlgorithmIdentifier(PKCSObjectIdentifiers.sha256WithRSAEncryption, DERNull.INSTANCE)
                val subject = X500Name("CN=localhost")
                val now = System.currentTimeMillis()
                // bcprov is already an app dependency; no extra instrumentation dependency is needed.
                val tbs = V3TBSCertificateGenerator().apply {
                    setSerialNumber(ASN1Integer(BigInteger.ONE))
                    setSignature(algorithm)
                    setIssuer(subject)
                    setSubject(subject)
                    setStartDate(Time(Date(now - 60_000)))
                    setEndDate(Time(Date(now + 86_400_000)))
                    setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(keys.public.encoded))
                    setExtensions(
                        Extensions(
                            arrayOf(
                                Extension.create(Extension.basicConstraints, true, BasicConstraints(false)),
                                Extension.create(Extension.subjectAlternativeName, false, GeneralNames(GeneralName(GeneralName.dNSName, "localhost")))
                            )
                        )
                    )
                }.generateTBSCertificate()
                val signature = Signature.getInstance("SHA256withRSA").apply {
                    initSign(keys.private)
                    update(tbs.encoded)
                }.sign()
                val encoded = DERSequence(arrayOf(tbs, algorithm, DERBitString(signature))).encoded
                val certificate = CertificateFactory.getInstance("X.509").generateCertificate(encoded.inputStream()) as X509Certificate
                return Identity(keys, certificate)
            }
        }
    }
}
