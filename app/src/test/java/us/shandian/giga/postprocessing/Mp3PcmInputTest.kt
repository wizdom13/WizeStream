/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import android.media.AudioFormat
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class Mp3PcmInputTest {
    @Test
    fun formatOrCodecConfigAloneCannotFinalizeAnEmptyDownload() {
        val input = Mp3PcmInput()
        input.configure(2, AudioFormat.ENCODING_PCM_16BIT)
        assertThrows(IOException::class.java) { input.requireAudio() }
        assertThrows(IOException::class.java) { input.accept(0) }
        assertThrows(IOException::class.java) { input.accept(2) }
        assertThrows(IOException::class.java) { input.requireAudio() }
        input.accept(4)
        input.requireAudio()
    }

    @Test
    fun monoWorksButFloatAndSurroundAreRejected() {
        val input = Mp3PcmInput()
        assertThrows(IOException::class.java) { input.configure(1, AudioFormat.ENCODING_PCM_FLOAT) }
        assertThrows(IOException::class.java) { input.configure(6, AudioFormat.ENCODING_PCM_16BIT) }
        input.configure(1, AudioFormat.ENCODING_PCM_16BIT)
        input.accept(2)
        input.requireAudio()
    }

    @Test
    fun invalidInputNeverStartsASecondEncodingAttempt() {
        val calls = mutableListOf<Boolean>()
        assertThrows(IOException::class.java) {
            Mp3ConversionRetry.run({ native ->
                calls.add(native)
                val input = Mp3PcmInput()
                input.configure(2, AudioFormat.ENCODING_PCM_16BIT)
                input.accept(7)
            }, {}, { error("Invalid PCM cannot be repaired by switching encoders") })
        }
        assertEquals(listOf(true), calls)
    }
}
