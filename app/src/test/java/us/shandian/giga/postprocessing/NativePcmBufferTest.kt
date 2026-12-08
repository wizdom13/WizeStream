/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NativePcmBufferTest {
    @Test
    fun bulkReadsKeepInterleavingAndConsumeOnlyTheCurrentBufferRange() {
        for (direct in listOf(false, true)) {
            val source = if (direct) ByteBuffer.allocateDirect(20) else ByteBuffer.allocate(20)
            source.order(ByteOrder.LITTLE_ENDIAN)
            source.putShort(99)
            val expected = shortArrayOf(-32768, 32767, -1, 0, 100, -100)
            expected.forEach { source.putShort(it) }
            source.putShort(99)
            source.position(2)
            source.limit(14)
            val reader = NativePcmBuffer(source, 2)
            val target = ShortArray(4)
            assertEquals(2, reader.readInto(target))
            assertArrayEquals(expected.copyOfRange(0, 4), target)
            assertEquals(10, source.position())
            assertEquals(1, reader.readInto(target))
            assertArrayEquals(expected.copyOfRange(4, 6), target.copyOfRange(0, 2))
            assertEquals(14, source.position())
            assertFalse(reader.hasRemaining())
        }
    }

    @Test
    fun monoBuffersPreserveSignedSamplesAcrossChunks() {
        val source = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN)
        source.putShort(-12).putShort(34).putShort(-56).flip()
        val reader = NativePcmBuffer(source, 1)
        val target = ShortArray(2)
        assertEquals(2, reader.readInto(target))
        assertArrayEquals(shortArrayOf(-12, 34), target)
        assertEquals(1, reader.readInto(target))
        assertEquals((-56).toShort(), target[0])
        assertFalse(reader.hasRemaining())
    }
}
