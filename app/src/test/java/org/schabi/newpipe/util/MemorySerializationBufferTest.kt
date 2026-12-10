/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemorySerializationBufferTest {
    @Test
    fun readsOnlyWrittenPrefixAndRejectsSubsequentWrites() {
        val buffer = MemorySerializationBuffer()
        val bytes = ByteArray(4097) { it.toByte() }
        buffer.write(bytes)
        buffer.openInput().use { assertArrayEquals(bytes, it.readBytes()) }
        assertTrue(runCatching { buffer.write(1) }.isFailure)
        assertTrue(runCatching { buffer.openInput() }.isFailure)
    }

    @Test
    fun completeObjectStreamIsReadableAfterOutputCloses() {
        val buffer = MemorySerializationBuffer()
        ObjectOutputStream(buffer).use { it.writeObject(arrayListOf("a", "b")) }
        ObjectInputStream(buffer.openInput()).use { assertEquals(listOf("a", "b"), it.readObject()) }
    }
}
