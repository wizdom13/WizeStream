/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.assertTrue
import org.junit.Test

class Mp3PcmEncodersTest {
    @Test
    fun explicitJavaFallbackWritesACompleteStream() {
        val output = ByteArrayOutputStream()
        Mp3PcmEncoders.create(44100, 2, 192, output, false).use { encoder ->
            assertTrue(encoder is JavaLamePcmEncoder)
            encoder.encode(ByteBuffer.allocate(44100 * 4))
            encoder.finish()
        }
        assertTrue(output.size() > 0)
    }
}
