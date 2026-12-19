package org.schabi.newpipe.network

import java.io.ByteArrayOutputStream
import java.io.EOFException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SocksConnectionProbeTest {
    @Test
    fun requestsAProxyResolvedDestinationAndConsumesTheWholeReply() {
        val out = ByteArrayOutputStream()
        val reply = byteArrayOf(5, 0, 5, 0, 0, 1, 10, 0, 0, 1, 0, 80).inputStream()
        assertEquals(SocksConnectionProbe.Outcome.CONNECTED, SocksConnectionProbe.check(reply, out))
        assertEquals(0, reply.available())
        assertArrayEquals(
            byteArrayOf(5, 2, 0, 2, 5, 1, 0, 3, 10) + "github.com".toByteArray() + byteArrayOf(1, 187.toByte()),
            out.toByteArray()
        )
    }

    @Test
    fun neverSendsCredentialsOrTreatsAnIncompleteReplyAsSuccess() {
        val out = ByteArrayOutputStream()
        assertEquals(SocksConnectionProbe.Outcome.AUTH_REQUIRED, SocksConnectionProbe.check(byteArrayOf(5, 2).inputStream(), out))
        assertEquals(4, out.size())
        assertEquals(SocksConnectionProbe.Outcome.REJECTED, SocksConnectionProbe.check(byteArrayOf(5, 0, 5, 4).inputStream(), out))
        assertEquals(SocksConnectionProbe.Outcome.INVALID_REPLY, SocksConnectionProbe.check(byteArrayOf(4, 0).inputStream(), out))
        assertThrows(EOFException::class.java) {
            SocksConnectionProbe.check(byteArrayOf(5, 0, 5, 0, 0, 4).inputStream(), out)
        }
    }
}
