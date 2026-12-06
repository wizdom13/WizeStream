/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class Mp3ConversionTimingsTest {
    @Test
    fun recordsOutputSeparatelyWithoutDoubleCountingEncoderWrites() {
        var clock = 0L
        val timings = Mp3ConversionTimings { clock }
        val saved = ByteArrayOutputStream()
        val output = timings.trackOutput(object : OutputStream() {
            override fun write(value: Int) {
                saved.write(value)
                clock += 2_000_000
            }

            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                saved.write(bytes, offset, length)
                clock += 4_000_000
            }

            override fun flush() {
                clock += 3_000_000
            }

            override fun close() {
                clock += 1_000_000
            }
        })

        val codecStarted = timings.start()
        clock += 7_000_000
        timings.recordCodec(codecStarted)
        timings.measureEncoding {
            clock += 5_000_000
            output.write(byteArrayOf(1, 2, 3))
            output.write(4)
        }
        timings.measureFinalization {
            clock += 6_000_000
            output.flush()
        }
        output.close()

        assertArrayEquals(byteArrayOf(1, 2, 3, 4), saved.toByteArray())
        assertEquals("codecAndInput=7, encode=5, tempOutput=10, encoderFinish=6", timings.summary())
    }
}
