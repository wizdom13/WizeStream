package org.schabi.newpipe.network

import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream

/** User-initiated SOCKS5 check. Only the proxy resolves the destination. */
internal object SocksConnectionProbe {
    enum class Outcome { CONNECTED, AUTH_REQUIRED, REJECTED, INVALID_REPLY }

    fun check(input: InputStream, output: OutputStream): Outcome {
        val reply = DataInputStream(input)
        // Advertise supported negotiation methods, but never transmit credentials.
        output.write(byteArrayOf(5, 2, 0, 2))
        output.flush()
        if (reply.readUnsignedByte() != 5) return Outcome.INVALID_REPLY
        when (reply.readUnsignedByte()) {
            0 -> Unit
            2 -> return Outcome.AUTH_REQUIRED
            255 -> return Outcome.REJECTED
            else -> return Outcome.INVALID_REPLY
        }
        val host = "github.com".toByteArray(Charsets.US_ASCII)
        output.write(byteArrayOf(5, 1, 0, 3, host.size.toByte()) + host + byteArrayOf(1, 187.toByte()))
        output.flush()
        if (reply.readUnsignedByte() != 5) return Outcome.INVALID_REPLY
        if (reply.readUnsignedByte() != 0) return Outcome.REJECTED
        if (reply.readUnsignedByte() != 0) return Outcome.INVALID_REPLY
        val length = when (reply.readUnsignedByte()) {
            1 -> 4
            3 -> reply.readUnsignedByte()
            4 -> 16
            else -> return Outcome.INVALID_REPLY
        }
        if (length == 0) return Outcome.INVALID_REPLY
        reply.readFully(ByteArray(length + 2))
        return Outcome.CONNECTED
    }
}
