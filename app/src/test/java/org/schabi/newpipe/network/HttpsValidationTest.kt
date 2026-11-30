/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.network

import java.io.Closeable
import java.io.IOException
import java.math.BigInteger
import java.net.InetAddress
import java.net.URL
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader

/** Real loopback TLS handshakes exercise the connection path used by playback and downloads. */
class HttpsValidationTest {
    private val originalDownloader = NewPipe.getDownloader()
    private val originalLocalization = NewPipe.getPreferredLocalization()
    private val originalCountry = NewPipe.getPreferredContentCountry()
    private val originalVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
    private val originalSocketFactory = HttpsURLConnection.getDefaultSSLSocketFactory()

    @Before
    fun initializeExtractorWithValidatedTrust() {
        val trustManager = LegacyTlsCompat.withAdditionalTrustAnchor(
            trustManager(original.certificate),
            additional.certificate
        )
        val context = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(trustManager), null)
        }
        HttpsURLConnection.setDefaultSSLSocketFactory(context.socketFactory)
        // Initialization previously replaced both the trust manager and hostname verifier.
        NewPipe.init(mock(Downloader::class.java))
    }

    @After
    fun restoreGlobalState() {
        try {
            NewPipe.init(originalDownloader, originalLocalization, originalCountry)
        } finally {
            HttpsURLConnection.setDefaultHostnameVerifier(originalVerifier)
            HttpsURLConnection.setDefaultSSLSocketFactory(originalSocketFactory)
        }
    }

    @Test
    fun validConnectionsKeepBothSystemAndAdditionalTrustAnchors() {
        for (identity in listOf(original, additional)) {
            LocalTlsServer(identity).use { server ->
                assertEquals("ok", read(server.url("localhost")))
            }
        }
    }

    @Test
    fun untrustedCertificateIsRejectedAfterExtractorInitialization() {
        LocalTlsServer(untrusted).use { server ->
            assertThrows(SSLHandshakeException::class.java) { read(server.url("localhost")) }
        }
    }

    @Test
    fun trustedCertificateWithWrongHostnameIsRejectedAfterExtractorInitialization() {
        LocalTlsServer(additional).use { server ->
            // The certificate trusts only DNS localhost, not the loopback IP address.
            // Providers can reject the hostname during the handshake or immediately afterward.
            assertThrows(IOException::class.java) { read(server.url("127.0.0.1")) }
        }
    }

    @Test
    @Suppress("DEPRECATION")
    fun legacyEntryPointKeepsPublishedAbiWithoutChangingHttpsDefaults() {
        val factory = HttpsURLConnection.getDefaultSSLSocketFactory()
        assertSame(originalVerifier, HttpsURLConnection.getDefaultHostnameVerifier())
        NewPipe.trustEveryone()
        assertSame(originalVerifier, HttpsURLConnection.getDefaultHostnameVerifier())
        assertSame(factory, HttpsURLConnection.getDefaultSSLSocketFactory())
        LocalTlsServer(untrusted).use { server ->
            assertThrows(SSLHandshakeException::class.java) { read(server.url("localhost")) }
        }
    }

    private fun read(url: URL): String {
        val connection = AppProxySelector.openConnection(url)
        connection.connectTimeout = TIMEOUT_MILLIS
        connection.readTimeout = TIMEOUT_MILLIS
        return try {
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private class LocalTlsServer(identity: Identity) : Closeable {
        private val connection = AtomicReference<SSLSocket?>()
        private val server = identity.serverContext().serverSocketFactory.createServerSocket(
            0,
            1,
            InetAddress.getByName("127.0.0.1")
        ) as SSLServerSocket
        private val worker = Thread({
            try {
                (server.accept() as SSLSocket).use { socket ->
                    connection.set(socket)
                    socket.soTimeout = TIMEOUT_MILLIS
                    socket.startHandshake()
                    val request = socket.inputStream.bufferedReader(Charsets.ISO_8859_1)
                    while (true) {
                        val line = request.readLine() ?: return@Thread
                        if (line.isEmpty()) break
                    }
                    socket.outputStream.write(
                        "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok"
                            .toByteArray(Charsets.ISO_8859_1)
                    )
                    socket.outputStream.flush()
                }
            } catch (_: IOException) {
                // A rejected client handshake or closing an unused listener is expected.
            }
        }, "https-validation-fixture").apply {
            isDaemon = true
            server.soTimeout = TIMEOUT_MILLIS
            start()
        }

        fun url(host: String) = URL("https://$host:${server.localPort}/media")

        override fun close() {
            server.close()
            connection.get()?.close()
            worker.join(TIMEOUT_MILLIS.toLong())
            assertFalse("TLS fixture must stop after each request", worker.isAlive)
        }
    }

    private data class Identity(val keyPair: KeyPair, val certificate: X509Certificate) {
        fun serverContext(): SSLContext {
            val keys = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setKeyEntry("server", keyPair.private, CharArray(0), arrayOf(certificate))
            }
            val manager = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                init(keys, CharArray(0))
            }
            return SSLContext.getInstance("TLS").apply { init(manager.keyManagers, null, null) }
        }
    }

    companion object {
        private const val TIMEOUT_MILLIS = 5_000
        private val original by lazy { identity() }
        private val additional by lazy { identity() }
        private val untrusted by lazy { identity() }

        private fun identity(): Identity {
            val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val subject = X500Name("CN=localhost")
            val now = System.currentTimeMillis()
            val certificate = JcaX509v3CertificateBuilder(
                subject,
                BigInteger(160, SecureRandom()),
                Date(now - 60_000),
                Date(now + 86_400_000),
                subject,
                keys.public
            ).apply {
                addExtension(Extension.basicConstraints, true, BasicConstraints(false))
                addExtension(
                    Extension.subjectAlternativeName,
                    false,
                    GeneralNames(GeneralName(GeneralName.dNSName, "localhost"))
                )
            }.build(JcaContentSignerBuilder("SHA256withRSA").build(keys.private))
            return Identity(keys, JcaX509CertificateConverter().getCertificate(certificate))
        }

        private fun trustManager(certificate: X509Certificate): X509TrustManager {
            val roots = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setCertificateEntry("system-root", certificate)
            }
            return TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                init(roots)
            }.trustManagers.filterIsInstance<X509TrustManager>().single()
        }
    }
}
