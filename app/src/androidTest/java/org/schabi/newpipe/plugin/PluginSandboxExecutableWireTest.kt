/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.os.Parcel
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30)
class PluginSandboxExecutableWireTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val bytes = ByteArray(112).apply {
        "dex\n035\u0000".toByteArray(Charsets.US_ASCII).copyInto(this)
    }
    private val digest = MessageDigest.getInstance("SHA-256").digest(bytes)

    @Test
    fun readsVerifiedBytesAndPreservesSenderOwnership() = withFrame { parcel ->
        val result = PluginSandboxExecutableWire.readAndVerify(parcel)
        assertEquals(7L, result.generation)
        assertEquals(9L, result.id)
        assertTrue(result.bytes.isReadOnly)
        val actual = ByteArray(result.bytes.remaining())
        result.bytes.get(actual)
        assertArrayEquals(bytes, actual)
    }

    @Test
    fun rejectsTrailingData() = withFrame(trailing = true) { parcel ->
        assertThrows(IllegalArgumentException::class.java) {
            PluginSandboxExecutableWire.readAndVerify(parcel)
        }
    }

    @Test
    fun rejectsWrongDigest() {
        val incorrect = digest.copyOf().apply { this[0] = (this[0].toInt() xor 1).toByte() }
        withFrame(expected = incorrect) { parcel ->
            assertThrows(IllegalArgumentException::class.java) {
                PluginSandboxExecutableWire.readAndVerify(parcel)
            }
        }
    }

    @Test
    fun rejectsDescriptorFreeFrames() {
        val parcel = Parcel.obtain()
        try {
            parcel.writeInt(1)
            parcel.setDataPosition(0)
            assertThrows(IllegalArgumentException::class.java) {
                PluginSandboxExecutableWire.readAndVerify(parcel)
            }
        } finally {
            parcel.recycle()
        }
    }

    @Test
    fun rejectsOversizedFrameWithoutReadingExecutable() = withFrame(expectUnread = true) { parcel ->
        parcel.setDataPosition(parcel.dataSize())
        parcel.writeByteArray(ByteArray(4096))
        parcel.setDataPosition(0)
        assertThrows(IllegalArgumentException::class.java) {
            PluginSandboxExecutableWire.readAndVerify(parcel)
        }
    }

    @Test
    fun rejectsInvalidHeaderFieldsWithoutReadingExecutable() {
        for (field in 0..3) {
            withFrame(expectUnread = true) { parcel ->
                // Locate the primitive fields without relying on the platform's token layout.
                parcel.enforceInterface("org.schabi.newpipe.plugin.sandbox.executable.v1")
                val versionOffset = parcel.dataPosition()
                parcel.readInt()
                val generationOffset = parcel.dataPosition()
                parcel.readLong()
                val idOffset = parcel.dataPosition()
                parcel.readLong()
                val lengthOffset = parcel.dataPosition()
                when (field) {
                    0 -> {
                        parcel.setDataPosition(versionOffset)
                        parcel.writeInt(999)
                    }

                    1 -> {
                        parcel.setDataPosition(generationOffset)
                        parcel.writeLong(0)
                    }

                    2 -> {
                        parcel.setDataPosition(idOffset)
                        parcel.writeLong(-1)
                    }

                    3 -> {
                        parcel.setDataPosition(lengthOffset)
                        parcel.writeInt(Int.MAX_VALUE)
                    }
                }
                parcel.setDataPosition(0)
                assertThrows(IllegalArgumentException::class.java) {
                    PluginSandboxExecutableWire.readAndVerify(parcel)
                }
            }
        }
    }

    private fun withFrame(
        trailing: Boolean = false,
        expected: ByteArray = digest,
        expectUnread: Boolean = false,
        test: (Parcel) -> Unit
    ) {
        PluginSandboxExecutableStaging.stage(
            context,
            ByteArrayInputStream(bytes),
            bytes.size,
            digest
        ).use { descriptor ->
            val parcel = Parcel.obtain()
            try {
                PluginSandboxExecutableWire.write(parcel, 7, 9, bytes.size, expected, descriptor)
                if (trailing) parcel.writeInt(1)
                parcel.setDataPosition(0)
                test(parcel)
                assertTrue(descriptor.fileDescriptor.valid())
                if (expectUnread) {
                    assertEquals(0L, Os.lseek(descriptor.fileDescriptor, 0L, OsConstants.SEEK_CUR))
                }
            } finally {
                parcel.recycle()
            }
        }
    }
}
