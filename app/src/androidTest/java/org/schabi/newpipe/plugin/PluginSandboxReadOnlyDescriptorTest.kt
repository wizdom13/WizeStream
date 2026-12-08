/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PluginSandboxReadOnlyDescriptorTest {
    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun consumesReadOnlyRegularFileAndClosesOwnedDescriptor() = withFixture { file, bytes ->
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val fd = descriptor.fileDescriptor
        val result = PluginSandboxReadOnlyDescriptor.consume(descriptor, bytes.size) { it.readBytes() }
        assertArrayEquals(bytes, result)
        assertFalse(fd.valid())
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun rejectsWritableWrongLengthAndNonzeroOffsetWithoutReading() = withFixture { file, bytes ->
        fun reject(descriptor: ParcelFileDescriptor, length: Int) {
            val fd = descriptor.fileDescriptor
            assertThrows(IllegalArgumentException::class.java) {
                PluginSandboxReadOnlyDescriptor.consume(descriptor, length) { error("Must not read invalid descriptor") }
            }
            assertFalse(fd.valid())
        }

        reject(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE), bytes.size)
        reject(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), bytes.size + 1)
        reject(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0)

        val positioned = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        Os.lseek(positioned.fileDescriptor, 1L, OsConstants.SEEK_SET)
        reject(positioned, bytes.size)
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun rejectsPipeEvenWhenItsWriterRemainsOpen() {
        val (reader, writer) = ParcelFileDescriptor.createPipe()
        writer.use {
            val fd = reader.fileDescriptor
            assertThrows(IllegalArgumentException::class.java) {
                PluginSandboxReadOnlyDescriptor.consume(reader, 1) { error("Must not read pipe") }
            }
            assertFalse(fd.valid())
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun closesDescriptorWhenReaderFails() = withFixture { file, bytes ->
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val fd = descriptor.fileDescriptor
        assertThrows(IllegalStateException::class.java) {
            PluginSandboxReadOnlyDescriptor.consume(descriptor, bytes.size) { error("Reader failure") }
        }
        assertFalse(fd.valid())
    }

    @Test
    @SdkSuppress(maxSdkVersion = 29)
    fun rejectsUnsupportedPlatformAndClosesDescriptor() = withFixture { file, bytes ->
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val fd = descriptor.fileDescriptor
        assertThrows(UnsupportedOperationException::class.java) {
            PluginSandboxReadOnlyDescriptor.consume(descriptor, bytes.size) { error("Must not read on unsupported platform") }
        }
        assertFalse(fd.valid())
    }

    private fun withFixture(test: (File, ByteArray) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("plugin-descriptor-", ".dex", context.cacheDir)
        try {
            val bytes = byteArrayOf(1, 2, 3, 4)
            file.writeBytes(bytes)
            test(file, bytes)
        } finally {
            file.delete()
        }
    }
}
