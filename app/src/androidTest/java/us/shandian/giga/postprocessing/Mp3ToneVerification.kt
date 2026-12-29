/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.os.SystemClock
import java.io.File
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** Decode the actual output. Metadata alone cannot detect silence, corrupted PCM or channel swaps. */
internal object Mp3ToneVerification {
    private const val RATE = 44_100
    private const val WAIT_US = 10_000L

    fun verify(file: File, channels: Int, seconds: Int): List<Double> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            extractor.selectTrack(0)
            val format = extractor.getTrackFormat(0)
            val decoder = MediaCodec.createDecoderByType("audio/mpeg")
            try {
                if (Build.VERSION.SDK_INT >= 24) format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                decoder.configure(format, null, null, 0)
                decoder.start()
                val tones = List(channels) { Tone(if (it == 0) 220 else 330) }
                decode(extractor, decoder, tones, seconds)
                return tones.map { it.verify(seconds) }
            } finally {
                decoder.release()
            }
        } finally {
            extractor.release()
        }
    }

    private fun decode(extractor: MediaExtractor, decoder: MediaCodec, tones: List<Tone>, seconds: Int) {
        val deadline = SystemClock.elapsedRealtime() + maxOf(60_000L, seconds * 2_000L)
        val info = MediaCodec.BufferInfo()
        var done = false
        while (true) {
            check(SystemClock.elapsedRealtime() < deadline) { "MP3 decode did not complete" }
            if (!done) {
                val slot = decoder.dequeueInputBuffer(WAIT_US)
                if (slot >= 0) {
                    val input = requireNotNull(decoder.getInputBuffer(slot))
                    input.clear()
                    val size = extractor.readSampleData(input, 0)
                    if (size < 0) {
                        decoder.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        done = true
                    } else {
                        decoder.queueInputBuffer(slot, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val slot = decoder.dequeueOutputBuffer(info, WAIT_US)
            if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val format = decoder.outputFormat
                assertEquals(RATE, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                assertEquals(tones.size, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                if (Build.VERSION.SDK_INT >= 24 && format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    assertEquals(AudioFormat.ENCODING_PCM_16BIT, format.getInteger(MediaFormat.KEY_PCM_ENCODING))
                }
            }
            if (slot < 0) continue
            try {
                if (info.size > 0) {
                    val pcm = requireNotNull(decoder.getOutputBuffer(slot)).order(ByteOrder.LITTLE_ENDIAN)
                    assertEquals(0, info.size % (tones.size * 2))
                    pcm.limit(info.offset + info.size)
                    pcm.position(info.offset)
                    while (pcm.hasRemaining()) {
                        for (channel in tones.indices) tones[channel].accept(pcm.short.toDouble())
                    }
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            } finally {
                decoder.releaseOutputBuffer(slot, false)
            }
        }
    }

    /** Goertzel energy at the expected frequency, independent of encoder delay and phase. */
    private class Tone(private val hz: Int) {
        private val coefficient = 2 * cos(2 * Math.PI * hz / RATE)
        private var samples = 0
        private var energy = 0.0
        private var previous = 0.0
        private var older = 0.0

        fun accept(value: Double) {
            samples++
            energy += value * value
            val next = value + coefficient * previous - older
            older = previous
            previous = next
        }

        fun verify(seconds: Int): Double {
            assertTrue("Unexpected decoded frame count $samples", abs(samples - RATE * seconds) < RATE / 4)
            assertTrue("Unexpected decoded level", sqrt(energy / samples) in 3000.0..9000.0)
            val power = previous * previous + older * older - coefficient * previous * older
            val fraction = 2 * power / (samples * energy)
            assertTrue("Expected $hz Hz, energy fraction $fraction", fraction in 0.80..1.01)
            return fraction
        }
    }
}
