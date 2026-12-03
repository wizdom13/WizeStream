/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import java.security.Principal
import java.security.cert.Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory

/** Preserves the configured HTTPS API while the HTTP guard owns the lease and cancellation. */
internal class VpnHttpsConnection(
    private val guarded: VpnHttpConnection,
    private val delegate: HttpsURLConnection
) : HttpsURLConnection(delegate.url) {
    override fun getHostnameVerifier(): HostnameVerifier = delegate.hostnameVerifier
    override fun setHostnameVerifier(verifier: HostnameVerifier?) {
        delegate.hostnameVerifier = verifier
    }
    override fun getSSLSocketFactory(): SSLSocketFactory = delegate.sslSocketFactory
    override fun setSSLSocketFactory(factory: SSLSocketFactory?) {
        delegate.sslSocketFactory = factory
    }

    // A platform accessor may establish or inspect its TLS session. Use the same request guard,
    // including its post-operation check and policy-aware IOException translation.
    override fun getCipherSuite(): String = guarded.requestIo { delegate.cipherSuite }
    override fun getLocalCertificates(): Array<Certificate>? = guarded.requestIo { delegate.localCertificates }
    override fun getServerCertificates(): Array<Certificate> = guarded.requestIo { delegate.serverCertificates }
    override fun getLocalPrincipal(): Principal? = guarded.requestIo { delegate.localPrincipal }
    override fun getPeerPrincipal(): Principal = guarded.requestIo { delegate.peerPrincipal }

    override fun connect() = guarded.connect()
    override fun disconnect() = guarded.disconnect()
    override fun usingProxy() = guarded.usingProxy()
    override fun getURL() = guarded.url
    override fun getResponseCode() = guarded.responseCode
    override fun getResponseMessage() = guarded.responseMessage
    override fun getHeaderFields() = guarded.headerFields
    override fun getHeaderField(name: String?) = guarded.getHeaderField(name)
    override fun getHeaderField(index: Int) = guarded.getHeaderField(index)
    override fun getHeaderFieldKey(index: Int) = guarded.getHeaderFieldKey(index)
    override fun getInputStream() = guarded.inputStream
    override fun getErrorStream() = guarded.errorStream
    override fun getOutputStream() = guarded.outputStream
    override fun setRequestMethod(method: String) {
        guarded.requestMethod = method
    }
    override fun getRequestMethod() = guarded.requestMethod
    override fun setRequestProperty(key: String, value: String) = guarded.setRequestProperty(key, value)
    override fun addRequestProperty(key: String, value: String) = guarded.addRequestProperty(key, value)
    override fun getRequestProperty(key: String) = guarded.getRequestProperty(key)
    override fun getRequestProperties() = guarded.requestProperties
    override fun setConnectTimeout(timeout: Int) {
        guarded.connectTimeout = timeout
    }
    override fun getConnectTimeout() = guarded.connectTimeout
    override fun setReadTimeout(timeout: Int) {
        guarded.readTimeout = timeout
    }
    override fun getReadTimeout() = guarded.readTimeout
    override fun setInstanceFollowRedirects(follow: Boolean) {
        guarded.instanceFollowRedirects = follow
    }
    override fun getInstanceFollowRedirects() = guarded.instanceFollowRedirects
    override fun setDoInput(enabled: Boolean) {
        guarded.doInput = enabled
    }
    override fun getDoInput() = guarded.doInput
    override fun setDoOutput(enabled: Boolean) {
        guarded.doOutput = enabled
    }
    override fun getDoOutput() = guarded.doOutput
    override fun setUseCaches(enabled: Boolean) {
        guarded.useCaches = enabled
    }
    override fun getUseCaches() = guarded.useCaches
    override fun setDefaultUseCaches(enabled: Boolean) {
        guarded.defaultUseCaches = enabled
    }
    override fun getDefaultUseCaches() = guarded.defaultUseCaches
    override fun setAllowUserInteraction(enabled: Boolean) {
        guarded.allowUserInteraction = enabled
    }
    override fun getAllowUserInteraction() = guarded.allowUserInteraction
    override fun setIfModifiedSince(value: Long) {
        guarded.ifModifiedSince = value
    }
    override fun getIfModifiedSince() = guarded.ifModifiedSince
    override fun setFixedLengthStreamingMode(length: Int) = guarded.setFixedLengthStreamingMode(length)
    override fun setFixedLengthStreamingMode(length: Long) = guarded.setFixedLengthStreamingMode(length)
    override fun setChunkedStreamingMode(length: Int) = guarded.setChunkedStreamingMode(length)
}
