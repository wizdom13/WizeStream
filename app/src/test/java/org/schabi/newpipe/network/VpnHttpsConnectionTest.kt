/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import android.app.Application
import android.net.Network
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Proxy
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.security.Principal
import java.security.cert.Certificate
import java.util.concurrent.Executor
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocketFactory
import javax.security.auth.x500.X500Principal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class VpnHttpsConnectionTest {
    private val direct = Executor { it.run() }

    @Test
    fun openingHttpsPreservesConfiguredTlsSettingsAndGlobalDefaults() {
        val globalFactory = HttpsURLConnection.getDefaultSSLSocketFactory()
        val globalVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        val configuredFactory = mock(SSLSocketFactory::class.java)
        val changedFactory = mock(SSLSocketFactory::class.java)
        val changedVerifier = HostnameVerifier { _, _ -> false }
        val fixture = Fixture()
        val policy = VpnConnectionPolicy({ VpnRoute(false, null) }, direct)
        val connection = policy.openConnection(fixture.url, null) {
            assertSame(fixture.delegate, it)
            (it as HttpsURLConnection).sslSocketFactory = configuredFactory
            it
        } as HttpsURLConnection
        try {
            assertSame(globalVerifier, connection.hostnameVerifier)
            assertSame(configuredFactory, connection.sslSocketFactory)
            assertEquals(0, fixture.delegate.connects)
            connection.hostnameVerifier = changedVerifier
            connection.sslSocketFactory = changedFactory
            assertSame(changedVerifier, fixture.delegate.hostnameVerifier)
            assertSame(changedVerifier, connection.hostnameVerifier)
            assertSame(changedFactory, fixture.delegate.sslSocketFactory)
            assertSame(changedFactory, connection.sslSocketFactory)
            assertSame(globalFactory, HttpsURLConnection.getDefaultSSLSocketFactory())
            assertSame(globalVerifier, HttpsURLConnection.getDefaultHostnameVerifier())
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun httpsForwardsHttpConfigurationResponsesAndNegotiatedTlsIdentity() {
        val fixture = Fixture()
        val policy = VpnConnectionPolicy({ VpnRoute(false, null) }, direct)
        val connection = policy.openConnection(fixture.url, null) { it } as HttpsURLConnection
        val delegate = fixture.delegate
        try {
            assertThrows(IllegalStateException::class.java) { connection.cipherSuite }
            connection.requestMethod = "POST"
            connection.connectTimeout = 123
            connection.readTimeout = 456
            connection.instanceFollowRedirects = false
            connection.doInput = false
            connection.doOutput = true
            connection.useCaches = false
            connection.allowUserInteraction = true
            connection.ifModifiedSince = 789
            connection.setRequestProperty("Range", "bytes=1-3")
            connection.addRequestProperty("Accept", "text/plain")
            connection.setFixedLengthStreamingMode(3L)
            assertEquals("POST", delegate.requestMethod)
            assertEquals(delegate.requestMethod, connection.requestMethod)
            assertEquals(123, delegate.connectTimeout)
            assertEquals(123, connection.connectTimeout)
            assertEquals(456, delegate.readTimeout)
            assertEquals(456, connection.readTimeout)
            assertFalse(delegate.instanceFollowRedirects)
            assertFalse(connection.instanceFollowRedirects)
            assertFalse(delegate.doInput)
            assertFalse(connection.doInput)
            assertTrue(delegate.doOutput)
            assertTrue(connection.doOutput)
            assertFalse(delegate.useCaches)
            assertFalse(connection.useCaches)
            assertTrue(delegate.allowUserInteraction)
            assertTrue(connection.allowUserInteraction)
            assertEquals(789, delegate.ifModifiedSince)
            assertEquals(789, connection.ifModifiedSince)
            assertEquals("bytes=1-3", delegate.getRequestProperty("Range"))
            assertEquals(delegate.requestProperties, connection.requestProperties)
            assertEquals(3, delegate.fixedLength)
            assertEquals(fixture.url, connection.url)
            assertFalse(connection.usingProxy())

            connection.connect()
            assertEquals(1, delegate.connects)
            assertEquals(206, connection.responseCode)
            assertEquals("Partial Content", connection.responseMessage)
            assertEquals(delegate.headerFields, connection.headerFields)
            assertEquals("Content-Type", connection.getHeaderFieldKey(0))
            assertEquals("text/plain", connection.getHeaderField(0))
            assertEquals("text/plain", connection.contentType)
            assertEquals(3, connection.contentLength)
            assertEquals("abc", connection.inputStream.bufferedReader().readText())
            assertEquals("error", connection.errorStream.bufferedReader().readText())
            connection.outputStream.use { it.write("out".toByteArray()) }
            assertEquals("out", delegate.output.toString("UTF-8"))
            assertEquals("TLS_FIXTURE", connection.cipherSuite)
            assertSame(delegate.peerCertificates, connection.serverCertificates)
            assertSame(delegate.peerIdentity, connection.peerPrincipal)
            assertNull(connection.localCertificates)
            assertNull(connection.localPrincipal)
            delegate.clientCertificates = delegate.peerCertificates
            delegate.clientIdentity = X500Principal("CN=client")
            assertSame(delegate.clientCertificates, connection.localCertificates)
            assertSame(delegate.clientIdentity, connection.localPrincipal)
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun vpnReplacementInvalidatesHttpsBodiesAndTlsAccessBeforeAsyncDisconnect() {
        val fixture = Fixture()
        val vpn = mock(Network::class.java)
        doReturn(fixture.delegate).`when`(vpn).openConnection(fixture.url, Proxy.NO_PROXY)
        var route = VpnRoute(true, vpn)
        val retirements = ArrayDeque<Runnable>()
        val policy = VpnConnectionPolicy({ route }, Executor { retirements.add(it) })
        val connection = policy.openConnection(fixture.url, Proxy.NO_PROXY) { it } as HttpsURLConnection
        connection.connect()
        val input = connection.inputStream
        val error = connection.errorStream
        val output = connection.outputStream
        assertEquals('a'.code, input.read())
        output.write('x'.code)

        route = VpnRoute(true, mock(Network::class.java))
        policy.refresh()
        assertEquals(0, fixture.delegate.disconnects)
        for (operation in listOf<() -> Unit>(
            { connection.connect() },
            { connection.responseCode },
            { connection.getHeaderField("Content-Type") },
            { input.read() },
            { input.skip(1) },
            { error.read() },
            { output.write('y'.code) },
            { output.flush() },
            { connection.cipherSuite },
            { connection.serverCertificates },
            { connection.peerPrincipal },
            { connection.localCertificates },
            { connection.localPrincipal }
        )) {
            assertThrows(VpnRequiredException::class.java, operation)
        }
        assertEquals("x", fixture.delegate.output.toString("UTF-8"))
        assertEquals(2, fixture.delegate.input.available())
        while (retirements.isNotEmpty()) retirements.removeFirst().run()
        assertEquals(1, fixture.delegate.disconnects)
        verify(vpn).openConnection(fixture.url, Proxy.NO_PROXY)
    }

    @Test
    fun tlsCertificateFailureIsTranslatedOnlyWhenItsRouteWasRetired() {
        for (loseRoute in listOf(false, true)) {
            val fixture = Fixture()
            var route = VpnRoute(false, null)
            val policy = VpnConnectionPolicy({ route }, direct)
            val connection = policy.openConnection(fixture.url, null) { it } as HttpsURLConnection
            val failure = SSLPeerUnverifiedException("Fixture peer is unverified")
            fixture.delegate.readPeerCertificates = {
                if (loseRoute) route = VpnRoute(true, null)
                throw failure
            }
            connection.connect()
            val error = assertThrows(IOException::class.java) { connection.serverCertificates }
            if (loseRoute) {
                assertTrue(error is VpnRequiredException)
                assertSame(failure, error.cause)
                assertEquals(1, fixture.delegate.disconnects)
            } else {
                assertSame(failure, error)
                assertEquals(0, fixture.delegate.disconnects)
                connection.disconnect()
            }
        }
    }

    @Test
    fun explicitHttpsDisconnectUnregistersTheGuardAndCannotBeReused() {
        val fixture = Fixture()
        var route = VpnRoute(false, null)
        val policy = VpnConnectionPolicy({ route }, direct)
        val connection = policy.openConnection(fixture.url, null) { it } as HttpsURLConnection
        connection.connect()
        connection.disconnect()
        assertThrows(IOException::class.java) { connection.connect() }
        assertThrows(IOException::class.java) { connection.cipherSuite }
        assertEquals(1, fixture.delegate.connects)
        route = VpnRoute(true, null)
        policy.refresh()
        assertEquals(1, fixture.delegate.disconnects)
    }

    private class Fixture {
        val url: URL = URL(
            null,
            "https://private.example/file",
            object : URLStreamHandler() {
                override fun openConnection(url: URL): URLConnection = delegate
            }
        )
        val delegate = FakeHttpsConnection(url)
    }

    private class FakeHttpsConnection(url: URL) : HttpsURLConnection(url) {
        var connects = 0
        var disconnects = 0
        val input = ByteArrayInputStream("abc".toByteArray())
        val output = ByteArrayOutputStream()
        val peerCertificates = arrayOf(mock(Certificate::class.java))
        val peerIdentity = X500Principal("CN=server")
        var clientCertificates: Array<Certificate>? = null
        var clientIdentity: Principal? = null
        var readPeerCertificates: (() -> Unit)? = null
        val fixedLength: Long get() = fixedContentLengthLong

        override fun connect() {
            connects++
            connected = true
        }
        override fun disconnect() {
            disconnects++
        }
        override fun usingProxy() = false
        override fun getResponseCode() = HTTP_PARTIAL
        override fun getResponseMessage() = "Partial Content"
        override fun getHeaderFields() = linkedMapOf("Content-Type" to listOf("text/plain"), "Content-Length" to listOf("3"))
        override fun getHeaderField(name: String?) = headerFields.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.first()
        override fun getHeaderField(index: Int) = headerFields.values.elementAtOrNull(index)?.first()
        override fun getHeaderFieldKey(index: Int) = headerFields.keys.elementAtOrNull(index)
        override fun getInputStream() = input
        override fun getErrorStream() = ByteArrayInputStream("error".toByteArray())
        override fun getOutputStream() = output
        override fun getCipherSuite(): String {
            check(connected)
            return "TLS_FIXTURE"
        }
        override fun getLocalCertificates(): Array<Certificate>? = clientCertificates
        override fun getServerCertificates(): Array<Certificate> {
            readPeerCertificates?.invoke()
            return peerCertificates
        }
        override fun getLocalPrincipal(): Principal? = clientIdentity
        override fun getPeerPrincipal(): Principal = peerIdentity
    }
}
