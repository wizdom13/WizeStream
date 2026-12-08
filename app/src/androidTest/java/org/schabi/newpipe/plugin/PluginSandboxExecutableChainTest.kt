/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the merged staging and receiver foundations without loading executable code. */
@RunWith(AndroidJUnit4::class)
class PluginSandboxExecutableChainTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    // A synthetic header fixture, not a structurally valid or executable DEX.
    private fun fixture(): ByteArray = ByteArray(112) { it.toByte() }.apply {
        "dex\n035\u0000".toByteArray(Charsets.US_ASCII).copyInto(this)
    }

    private fun digest(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun verifiedStagingTransfersReadOnlyBytesAndClosesDescriptor() {
        val bytes = fixture()
        val expected = digest(bytes)
        val descriptor = PluginSandboxExecutableStaging.stage(
            context,
            ByteArrayInputStream(bytes),
            bytes.size,
            expected
        )
        val fd = descriptor.fileDescriptor
        val buffer = PluginSandboxReadOnlyDescriptor.consume(descriptor, bytes.size) { input ->
            PluginSandboxDexInput.read(input, bytes.size, expected)
        }
        assertFalse(fd.valid())
        assertTrue(buffer.isReadOnly)
        assertEquals(0, buffer.position())
        val actual = ByteArray(buffer.remaining())
        buffer.get(actual)
        assertArrayEquals(bytes, actual)
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun independentlyRejectsReceiverDigestMismatchAndClosesDescriptor() {
        val bytes = fixture()
        val expected = digest(bytes)
        val descriptor = PluginSandboxExecutableStaging.stage(
            context,
            ByteArrayInputStream(bytes),
            bytes.size,
            expected
        )
        val fd = descriptor.fileDescriptor
        val incorrect = expected.copyOf().apply { this[0] = (this[0].toInt() xor 1).toByte() }
        assertThrows(IllegalArgumentException::class.java) {
            PluginSandboxReadOnlyDescriptor.consume(descriptor, bytes.size) { input ->
                PluginSandboxDexInput.read(input, bytes.size, incorrect)
            }
        }
        assertFalse(fd.valid())
    }

    @Test
    @SdkSuppress(maxSdkVersion = 29)
    fun rejectsStagedExecutableOnUnsupportedReceiverAndClosesDescriptor() {
        val bytes = fixture()
        val expected = digest(bytes)
        val descriptor = PluginSandboxExecutableStaging.stage(
            context,
            ByteArrayInputStream(bytes),
            bytes.size,
            expected
        )
        val fd = descriptor.fileDescriptor
        assertThrows(UnsupportedOperationException::class.java) {
            PluginSandboxReadOnlyDescriptor.consume(descriptor, bytes.size) {
                error("Unsupported receiver must not read executable input")
            }
        }
        assertFalse(fd.valid())
    }
}
