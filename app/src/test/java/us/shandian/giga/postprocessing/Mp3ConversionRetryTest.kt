/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import java.io.IOException
import java.io.InterruptedIOException
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class Mp3ConversionRetryTest {
    @Test
    fun retriesWholeTemporaryOutputWithoutKeepingPartialNativeFrames() {
        val file = Files.createTempFile("mp3-retry-", ".tmp").toFile()
        val source = byteArrayOf(1, 2, 3)
        val calls = mutableListOf<Boolean>()
        var fallbacks = 0
        try {
            Mp3ConversionRetry.run({ native ->
                calls.add(native)
                file.outputStream().use { output ->
                    output.write(if (native) byteArrayOf(9, 9, 9, 9) else source)
                    if (native) throw NativeMp3EncodingException("Injected encoder failure")
                }
            }, {}, { fallbacks++ })
            assertEquals(listOf(true, false), calls)
            assertEquals(1, fallbacks)
            assertArrayEquals(source, file.readBytes())
        } finally {
            file.delete()
        }
    }

    @Test
    fun cancellationAfterNativeFailurePreventsRetry() {
        val calls = mutableListOf<Boolean>()
        val cancelled = InterruptedIOException("cancelled")
        val thrown = assertThrows(InterruptedIOException::class.java) {
            Mp3ConversionRetry.run({ native ->
                calls.add(native)
                throw NativeMp3EncodingException("failure")
            }, { throw cancelled }, { error("Must not restart") })
        }
        assertSame(cancelled, thrown)
        assertEquals(listOf(true), calls)
    }

    @Test
    fun storageFailureDoesNotTriggerEncoderFallback() {
        val failure = IOException("storage failure")
        val calls = mutableListOf<Boolean>()
        val thrown = assertThrows(IOException::class.java) {
            Mp3ConversionRetry.run({ native ->
                calls.add(native)
                throw failure
            }, { error("Unexpected cancellation check") }, { error("Must not restart") })
        }
        assertSame(failure, thrown)
        assertEquals(listOf(true), calls)
    }
}
