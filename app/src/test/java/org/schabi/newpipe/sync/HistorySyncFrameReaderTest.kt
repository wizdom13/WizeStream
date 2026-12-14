/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.sync

import io.netty.buffer.Unpooled
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class HistorySyncFrameReaderTest {
    @Test
    fun fragmentedHeaderAndPayloadAreReassembledExactly() {
        val payload = ByteArray(MAX_BYTES) { (it % 251).toByte() }
        val wire = frame(payload)
        val reader = HistorySyncFrameReader(MAX_BYTES)
        var offset = 0
        while (offset < wire.size) {
            val count = minOf(if (offset < Int.SIZE_BYTES) 1 else 37, wire.size - offset)
            val result = receive(reader, wire.copyOfRange(offset, offset + count))
            offset += count
            if (offset == wire.size) {
                assertArrayEquals(payload, result)
            } else {
                assertNull(result)
            }
        }
    }

    @Test
    fun headerOnlyAndEmptyChunksDoNotCompleteAFrame() {
        val reader = HistorySyncFrameReader(MAX_BYTES)
        val payload = byteArrayOf(1, 2, 3)
        assertNull(receive(reader, header(payload.size)))
        assertNull(receive(reader, byteArrayOf()))
        assertArrayEquals(payload, receive(reader, payload))
    }

    @Test
    fun invalidLengthsAreRejectedBeforeReceivingPayload() {
        listOf(-1, 0, MAX_BYTES + 1, Int.MAX_VALUE).forEach { size ->
            val reader = HistorySyncFrameReader(MAX_BYTES)
            assertThrows(HistorySyncException::class.java) {
                receive(reader, header(size))
            }
            assertThrows(HistorySyncException::class.java) {
                receive(reader, frame(byteArrayOf(1)))
            }
        }
    }

    @Test
    fun trailingDataInTheSameChunkDoesNotDeliverAFrame() {
        val reader = HistorySyncFrameReader(MAX_BYTES)
        assertThrows(HistorySyncException::class.java) {
            receive(reader, frame(byteArrayOf(1)) + byteArrayOf(2))
        }
    }

    @Test
    fun subsequentFrameIsRejectedAfterSuccessfulDelivery() {
        val reader = HistorySyncFrameReader(MAX_BYTES)
        val payload = byteArrayOf(1, 2)
        assertArrayEquals(payload, receive(reader, frame(payload)))
        assertNull(receive(reader, byteArrayOf()))
        assertThrows(HistorySyncException::class.java) {
            receive(reader, frame(payload))
        }
    }

    @Test
    fun discardedPartialFrameCannotBeResumed() {
        val reader = HistorySyncFrameReader(MAX_BYTES)
        assertNull(receive(reader, header(4) + byteArrayOf(1, 2)))
        reader.discard()
        assertThrows(HistorySyncException::class.java) {
            receive(reader, byteArrayOf(3, 4))
        }
    }

    private fun receive(reader: HistorySyncFrameReader, bytes: ByteArray): ByteArray? {
        val message = Unpooled.wrappedBuffer(bytes)
        return try {
            reader.accept(message)
        } finally {
            message.release()
        }
    }

    private fun header(size: Int): ByteArray = ByteBuffer.allocate(Int.SIZE_BYTES).putInt(size).array()

    private fun frame(payload: ByteArray): ByteArray = header(payload.size) + payload

    companion object {
        private const val MAX_BYTES = 1024 * 1024
    }
}
