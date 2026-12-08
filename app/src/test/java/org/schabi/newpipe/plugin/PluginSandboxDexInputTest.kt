/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSandboxDexInputTest {
    // Synthetic header only: these tests never load or execute DEX code.
    private fun fixture() = ByteArray(112).apply {
        "dex\n035\u0000".toByteArray(Charsets.US_ASCII).copyInto(this)
    }

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    @Test
    fun returnsOnlyVerifiedBytesInReadOnlyBuffer() {
        val bytes = fixture()
        val buffer = PluginSandboxDexInput.read(ByteArrayInputStream(bytes), bytes.size, digest(bytes))
        assertTrue(buffer.isReadOnly)
        assertEquals(0, buffer.position())
        val actual = ByteArray(buffer.remaining())
        buffer.get(actual)
        assertArrayEquals(bytes, actual)
    }

    @Test
    fun rejectsInvalidSizeBeforeReadingInput() {
        val unreadable = object : InputStream() {
            override fun read(): Int = error("Must not read invalid input")
        }
        for (size in listOf(-1, 111, PluginSandboxDexInput.MAX_BYTES + 1)) {
            assertThrows(IllegalArgumentException::class.java) {
                PluginSandboxDexInput.read(unreadable, size, ByteArray(32))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            PluginSandboxDexInput.read(unreadable, 112, ByteArray(31))
        }
    }

    @Test
    fun rejectsTruncatedExtendedAndModifiedInputs() {
        val bytes = fixture()
        val hash = digest(bytes)
        for (invalid in listOf(bytes.copyOf(111), bytes.copyOf(113), bytes.copyOf().apply { this[20] = 1 })) {
            assertThrows(IllegalArgumentException::class.java) {
                PluginSandboxDexInput.read(ByteArrayInputStream(invalid), bytes.size, hash)
            }
        }
    }

    @Test
    fun rejectsUnsupportedFormatEvenWithMatchingDigest() {
        val bytes = fixture().apply { this[4] = '9'.code.toByte() }
        assertThrows(IllegalArgumentException::class.java) {
            PluginSandboxDexInput.read(ByteArrayInputStream(bytes), bytes.size, digest(bytes))
        }
    }

    @Test
    fun handlesShortReadsWithoutLosingBytes() {
        val bytes = fixture()
        val stream = object : ByteArrayInputStream(bytes) {
            private var first = true
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (first) {
                    first = false
                    return 0
                }
                return super.read(buffer, offset, minOf(length, 3))
            }
        }
        val result = PluginSandboxDexInput.read(stream, bytes.size, digest(bytes))
        val actual = ByteArray(result.remaining())
        result.get(actual)
        assertArrayEquals(bytes, actual)
    }
}
