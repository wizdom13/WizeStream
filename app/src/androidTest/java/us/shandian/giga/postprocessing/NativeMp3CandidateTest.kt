/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.BuildConfig

@RunWith(AndroidJUnit4::class)
class NativeMp3CandidateTest {
    @Test
    fun applicationBackendEncodesReadableMonoAndStereoAudio() {
        val required = InstrumentationRegistry.getArguments().getString("nativeMp3CandidateRequired") == "true"
        if (required) {
            assertTrue("Qualification must enable the application backend", BuildConfig.NATIVE_MP3_CANDIDATE)
        } else {
            assumeTrue(BuildConfig.NATIVE_MP3_CANDIDATE)
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.assets.open("native-mp3/LAME-COPYING.txt").use { input ->
            assertTrue("Candidate license asset is empty", input.read() != -1)
        }
        context.assets.open("native-mp3/source.txt").bufferedReader().use { source ->
            assertTrue(source.readText().contains("sha256=ddfe36cab873794038ae2c1210557ad34857a4b6bdc515785d1da9e175b1da1e"))
        }
        for (channels in 1..2) {
            val file = File.createTempFile("native-candidate-", ".mp3", context.cacheDir)
            try {
                file.outputStream().use { output ->
                    Mp3PcmEncoders.create(44100, channels, 192, output, true).use { encoder ->
                        assertTrue(encoder is NativeLamePcmEncoder)
                        repeat(3) { encoder.encode(ByteBuffer.allocate(44100 * channels * 2)) }
                        encoder.finish()
                    }
                }
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(file.absolutePath)
                    assertEquals(1, extractor.trackCount)
                    val format = extractor.getTrackFormat(0)
                    assertEquals("audio/mpeg", format.getString(MediaFormat.KEY_MIME))
                    assertEquals(channels, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                    assertEquals(44100, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                    assertTrue(format.getLong(MediaFormat.KEY_DURATION) in 2_000_000..4_000_000)
                } finally {
                    extractor.release()
                }
                val tones = ByteBuffer.allocate(44100 * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
                repeat(44100) { sample ->
                    repeat(channels) { channel ->
                        val hz = if (channel == 0) 220 else 330
                        tones.putShort((sin(2 * Math.PI * sample * hz / 44100) * 9000).toInt().toShort())
                    }
                }
                file.outputStream().use { output ->
                    Mp3PcmEncoders.create(44100, channels, 192, output, true).use { encoder ->
                        assertTrue(encoder is NativeLamePcmEncoder)
                        repeat(3) {
                            tones.rewind()
                            encoder.encode(tones)
                        }
                        encoder.finish()
                    }
                }
                Mp3ToneVerification.verify(file, channels, 3)
            } finally {
                file.delete()
            }
        }
    }
}
