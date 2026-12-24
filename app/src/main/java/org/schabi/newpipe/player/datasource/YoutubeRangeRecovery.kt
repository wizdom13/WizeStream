/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.datasource

import androidx.media3.datasource.DataSpec
import java.io.EOFException
import java.io.IOException
import java.net.ProtocolException
import java.net.SocketTimeoutException

/** One immediate continuation of a truncated, explicitly sized YouTube media response. */
internal class YoutubeRangeRecovery {
    private var expected = 0L
    private var resumed = false

    fun reset() {
        expected = 0
        resumed = false
    }

    fun expect(spec: DataSpec, length: Long, header: String?, skipped: Long, excluded: Boolean) {
        val uri = spec.uri
        expected = if (!excluded && length > 0 && spec.length == length &&
            header?.toLongOrNull() == length + skipped && spec.httpMethod == DataSpec.HTTP_METHOD_GET &&
            uri.host?.endsWith(".googlevideo.com") == true && uri.path == "/videoplayback" &&
            uri.getQueryParameter("range") == null
        ) {
            length
        } else {
            0
        }
    }

    @Throws(EOFException::class)
    fun checkEnd(read: Long) {
        if (read < expected) throw EOFException("Incomplete YouTube media range")
    }

    fun resume(spec: DataSpec, read: Long, error: IOException): DataSpec? {
        if (resumed || read !in 1 until expected || Thread.currentThread().isInterrupted) return null
        // SocketTimeoutException inherits InterruptedIOException. A cancelled read or a
        // read with ambiguous progress must always go back to Media3.
        val recoverable = when (error) {
            is EOFException -> true
            is SocketTimeoutException -> error.bytesTransferred == 0
            is ProtocolException -> error.message == "unexpected end of stream"
            else -> false
        }
        if (!recoverable) return null
        resumed = true
        return spec.subrange(read)
    }
}
