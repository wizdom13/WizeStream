/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.sync

import io.netty.buffer.Unpooled
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SyncFrameReaderTest {
    @Test
    fun fragmentedMaximumPlaylistFramePreservesPayload() {
        val reader = reader()
        val payload = ByteArray(MAX_BYTES) { (it % 251).toByte() }
        assertNull(receive(reader, header(payload.size)))
        var offset = 0
        while (offset < payload.size) {
            val end = minOf(offset + 997, payload.size)
            val result = receive(reader, payload.copyOfRange(offset, end))
            if (end == payload.size) {
                assertArrayEquals(payload, result)
            } else {
                assertNull(result)
            }
            offset = end
        }
    }

    @Test
    fun protocolSpecificErrorsArePreserved() {
        val invalid = reader()
        assertEquals(
            "invalid length",
            assertThrows(IllegalArgumentException::class.java) {
                receive(invalid, header(MAX_BYTES + 1))
            }.message
        )
        val extra = reader()
        assertEquals(
            "extra message",
            assertThrows(IllegalStateException::class.java) {
                receive(extra, header(1) + byteArrayOf(1, 2))
            }.message
        )
    }

    @Test
    fun interruptedFrameCannotResume() {
        val reader = reader()
        assertNull(receive(reader, header(3) + byteArrayOf(1)))
        reader.discard()
        assertThrows(IllegalStateException::class.java) {
            receive(reader, byteArrayOf(2, 3))
        }
    }

    private fun reader() = SyncFrameReader(
        MAX_BYTES,
        { IllegalArgumentException("invalid length") },
        { IllegalStateException("extra message") }
    )

    private fun receive(reader: SyncFrameReader, bytes: ByteArray): ByteArray? {
        val message = Unpooled.wrappedBuffer(bytes)
        return try {
            reader.accept(message)
        } finally {
            message.release()
        }
    }

    private fun header(size: Int): ByteArray = ByteBuffer.allocate(Int.SIZE_BYTES).putInt(size).array()

    companion object {
        private const val MAX_BYTES = 4 * 1024 * 1024
    }
}
