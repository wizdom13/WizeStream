/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PluginSandboxExecutableStagingTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
    private fun fixture() = ByteArray(112) { it.toByte() }
    private fun stagedFiles() = context.cacheDir.list().orEmpty()
        .filter { it.startsWith("plugin-executable-") }.toSet()

    @Test
    fun returnsReadOnlyUnlinkedDescriptorAtStart() {
        val bytes = fixture()
        val before = stagedFiles()
        val descriptor = PluginSandboxExecutableStaging.stage(
            context,
            ByteArrayInputStream(bytes),
            bytes.size,
            digest(bytes)
        )
        val fd = descriptor.fileDescriptor
        ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
            val failure = assertThrows(ErrnoException::class.java) {
                Os.write(fd, byteArrayOf(0), 0, 1)
            }
            assertEquals(OsConstants.EBADF, failure.errno)
            assertEquals(0L, Os.fstat(fd).st_nlink)
            assertEquals(0L, Os.lseek(fd, 0L, OsConstants.SEEK_CUR))
            assertEquals(before, stagedFiles())
            assertArrayEquals(bytes, input.readBytes())
        }
        assertFalse(fd.valid())
    }

    @Test
    fun rejectsMalformedLengthsAndDigestBeforeReading() {
        val input = object : InputStream() {
            override fun read(): Int = error("Must not read invalid input")
        }
        val before = stagedFiles()
        for (length in listOf(-1, 111, 8 * 1024 * 1024 + 1)) {
            assertThrows(IllegalArgumentException::class.java) {
                PluginSandboxExecutableStaging.stage(context, input, length, ByteArray(32))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            PluginSandboxExecutableStaging.stage(context, input, 112, ByteArray(31))
        }
        assertEquals(before, stagedFiles())
    }

    @Test
    fun rejectsTamperedTruncatedAndExtendedInputAndRemovesStagingFile() {
        val bytes = fixture()
        val before = stagedFiles()
        for (invalid in listOf(bytes.copyOf(111), bytes.copyOf(113), bytes.copyOf().apply { this[20] = 0 })) {
            assertThrows(IllegalArgumentException::class.java) {
                PluginSandboxExecutableStaging.stage(context, ByteArrayInputStream(invalid), bytes.size, digest(bytes))
            }
            assertEquals(before, stagedFiles())
        }
    }

    @Test
    fun handlesShortReadsAndCleansUpAfterSourceFailure() {
        val bytes = fixture()
        val before = stagedFiles()
        val short = object : ByteArrayInputStream(bytes) {
            private var first = true
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (first) {
                    first = false
                    return 0
                }
                return super.read(buffer, offset, minOf(length, 3))
            }
        }
        ParcelFileDescriptor.AutoCloseInputStream(
            PluginSandboxExecutableStaging.stage(context, short, bytes.size, digest(bytes))
        ).use { assertArrayEquals(bytes, it.readBytes()) }
        val broken = object : InputStream() {
            override fun read(): Int = error("Source failure")
        }
        assertThrows(IllegalStateException::class.java) {
            PluginSandboxExecutableStaging.stage(context, broken, bytes.size, digest(bytes))
        }
        assertEquals(before, stagedFiles())
    }
}
