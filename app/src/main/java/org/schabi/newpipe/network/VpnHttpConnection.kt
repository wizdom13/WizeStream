/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection

/** Keeps delayed connect, redirects and body reads under the same route lease. */
internal class VpnHttpConnection(
    private val delegate: HttpURLConnection,
    private val checkRoute: () -> Unit,
    private val verifyLease: () -> Unit,
    private val onRequestFailure: (IOException) -> Unit,
    private val onClose: (VpnHttpConnection) -> Unit
) : HttpURLConnection(delegate.url) {
    constructor(
        delegate: HttpURLConnection,
        checkRoute: () -> Unit,
        verifyLease: () -> Unit,
        onClose: (VpnHttpConnection) -> Unit
    ) : this(delegate, checkRoute, verifyLease, {}, onClose)

    @Volatile private var invalidated = false

    @Volatile private var closed = false

    fun invalidate() {
        invalidated = true
    }

    private fun check() {
        checkRoute()
        if (invalidated) throw VpnRequiredException("This connection was closed after a network policy change; retry.")
        if (closed) throw IOException("Connection closed")
    }

    private fun checkBody() {
        verifyLease()
        if (invalidated) throw VpnRequiredException("This connection was closed after a network policy change; retry.")
        if (closed) throw IOException("Connection closed")
    }

    private fun <T> guardedIo(verify: () -> Unit, read: () -> T): T {
        verify()
        try {
            return read().also { verify() }
        } catch (error: IOException) {
            try {
                checkRoute()
            } catch (policy: VpnRequiredException) {
                throw VpnRequiredException(policy.message.orEmpty(), error, policy.retryWithCurrentRoute)
            }
            throw error
        }
    }

    private fun <T> bodyIo(read: () -> T): T = guardedIo(::checkBody, read)

    internal fun <T> requestIo(read: () -> T): T = try {
        guardedIo(::check, read)
    } catch (error: IOException) {
        if (error !is VpnRequiredException) onRequestFailure(error)
        throw error
    }

    override fun connect() = requestIo { delegate.connect() }

    override fun disconnect() {
        closed = true
        onClose(this)
        delegate.disconnect()
    }

    override fun usingProxy() = delegate.usingProxy()
    override fun getURL() = delegate.url
    override fun getResponseCode(): Int = requestIo { delegate.responseCode }
    override fun getResponseMessage(): String? = requestIo { delegate.responseMessage }
    override fun getHeaderFields(): Map<String?, List<String>> = requestIo { delegate.headerFields }
    override fun getHeaderField(name: String?): String? = requestIo { delegate.getHeaderField(name) }
    override fun getHeaderField(index: Int): String? = requestIo { delegate.getHeaderField(index) }
    override fun getHeaderFieldKey(index: Int): String? = requestIo { delegate.getHeaderFieldKey(index) }
    override fun getInputStream(): InputStream = requestIo { guarded(delegate.inputStream) }
    override fun getErrorStream(): InputStream? = requestIo { delegate.errorStream?.let(::guarded) }
    override fun getOutputStream(): OutputStream = requestIo {
        object : FilterOutputStream(delegate.outputStream) {
            override fun write(value: Int) {
                bodyIo { out.write(value) }
            }
            override fun write(buffer: ByteArray, offset: Int, length: Int) {
                bodyIo { out.write(buffer, offset, length) }
            }
            override fun flush() {
                bodyIo { out.flush() }
            }
        }
    }

    private fun guarded(input: InputStream): InputStream = object : FilterInputStream(input) {
        override fun read(): Int {
            return bodyIo { input.read() }
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            return bodyIo { input.read(buffer, offset, length) }
        }
        override fun skip(count: Long): Long {
            return bodyIo { input.skip(count) }
        }
    }

    override fun setRequestMethod(method: String) {
        delegate.requestMethod = method
    }
    override fun getRequestMethod(): String = delegate.requestMethod
    override fun setRequestProperty(key: String, value: String) = delegate.setRequestProperty(key, value)
    override fun addRequestProperty(key: String, value: String) = delegate.addRequestProperty(key, value)
    override fun getRequestProperty(key: String): String? = delegate.getRequestProperty(key)
    override fun getRequestProperties(): Map<String, List<String>> = delegate.requestProperties
    override fun setConnectTimeout(timeout: Int) {
        delegate.connectTimeout = timeout
    }
    override fun getConnectTimeout(): Int = delegate.connectTimeout
    override fun setReadTimeout(timeout: Int) {
        delegate.readTimeout = timeout
    }
    override fun getReadTimeout(): Int = delegate.readTimeout
    override fun setInstanceFollowRedirects(follow: Boolean) {
        delegate.instanceFollowRedirects = follow
    }
    override fun getInstanceFollowRedirects(): Boolean = delegate.instanceFollowRedirects
    override fun setDoInput(enabled: Boolean) {
        delegate.doInput = enabled
    }
    override fun getDoInput(): Boolean = delegate.doInput
    override fun setDoOutput(enabled: Boolean) {
        delegate.doOutput = enabled
    }
    override fun getDoOutput(): Boolean = delegate.doOutput
    override fun setUseCaches(enabled: Boolean) {
        delegate.useCaches = enabled
    }
    override fun getUseCaches(): Boolean = delegate.useCaches
    override fun setDefaultUseCaches(enabled: Boolean) {
        delegate.defaultUseCaches = enabled
    }
    override fun getDefaultUseCaches(): Boolean = delegate.defaultUseCaches
    override fun setAllowUserInteraction(enabled: Boolean) {
        delegate.allowUserInteraction = enabled
    }
    override fun getAllowUserInteraction(): Boolean = delegate.allowUserInteraction
    override fun setIfModifiedSince(value: Long) {
        delegate.ifModifiedSince = value
    }
    override fun getIfModifiedSince(): Long = delegate.ifModifiedSince
    override fun setFixedLengthStreamingMode(length: Int) = delegate.setFixedLengthStreamingMode(length)
    override fun setFixedLengthStreamingMode(length: Long) = delegate.setFixedLengthStreamingMode(length)
    override fun setChunkedStreamingMode(length: Int) = delegate.setChunkedStreamingMode(length)
}
