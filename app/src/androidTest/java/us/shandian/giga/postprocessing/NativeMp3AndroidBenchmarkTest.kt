/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The JNI library is generated into the test APK, never into the release application. */
internal class NativeMp3ProbeEncoder(
    rate: Int,
    private val channels: Int,
    bitrate: Int,
    private val output: OutputStream
) : Closeable {
    private var handle: Long
    private val pcm = ShortArray(4096 * channels)
    private val encoded = ByteArray(4096 * 5 / 4 + 7200)
    private var finished = false

    init {
        System.loadLibrary("wizestream_mp3_probe")
        handle = nativeCreate(rate, channels, bitrate)
        check(handle != 0L) { "Native LAME initialization failed" }
    }

    fun encode(buffer: ByteBuffer) {
        check(handle != 0L && !finished)
        require(buffer.remaining() % (2 * channels) == 0)
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        while (buffer.hasRemaining()) {
            val frames = minOf(4096, buffer.remaining() / (2 * channels))
            for (i in 0 until frames * channels) {
                pcm[i] = buffer.getShort()
            }
            write(nativeEncode(handle, pcm, frames, channels, encoded))
        }
    }

    fun finish() {
        check(handle != 0L && !finished)
        finished = true
        write(nativeFinish(handle, encoded))
        output.flush()
    }

    private fun write(count: Int) {
        check(count in 0..encoded.size) { "Native LAME failed: $count" }
        output.write(encoded, 0, count)
    }

    override fun close() {
        if (handle != 0L) {
            nativeClose(handle)
            handle = 0
        }
    }

    private external fun nativeCreate(rate: Int, channels: Int, bitrate: Int): Long
    private external fun nativeEncode(handle: Long, pcm: ShortArray, frames: Int, channels: Int, output: ByteArray): Int
    private external fun nativeFinish(handle: Long, output: ByteArray): Int
    private external fun nativeClose(handle: Long)
}

@RunWith(AndroidJUnit4::class)
class NativeMp3AndroidBenchmarkTest {
    @Test
    fun compareJavaAndNativeOnAndroid() {
        assumeTrue("Enable the native instrumentation probe explicitly", InstrumentationRegistry.getArguments().getString("nativeMp3Benchmark") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = ByteBuffer.allocate(RATE * CHANNELS * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(RATE) { sample ->
            fixture.putShort((sin(2 * Math.PI * sample * 220 / RATE) * 9000).toInt().toShort())
            fixture.putShort((sin(2 * Math.PI * sample * 330 / RATE) * 9000).toInt().toShort())
        }
        val bytes = fixture.array()
        val javaFile = File.createTempFile("java-mp3-", ".mp3", context.cacheDir)
        val nativeFile = File.createTempFile("native-mp3-", ".mp3", context.cacheDir)
        try {
            fun javaRun(): Long {
                val start = System.nanoTime()
                javaFile.outputStream().buffered().use { output ->
                    JavaLamePcmEncoder(RATE, CHANNELS, BITRATE, output).use { encoder ->
                        repeat(SECONDS) { encoder.encode(ByteBuffer.wrap(bytes)) }
                        encoder.finish()
                    }
                }
                val ms = (System.nanoTime() - start) / 1_000_000
                verify(javaFile)
                return ms
            }
            fun nativeRun(): Long {
                val start = System.nanoTime()
                nativeFile.outputStream().buffered().use { output ->
                    NativeMp3ProbeEncoder(RATE, CHANNELS, BITRATE, output).use { encoder ->
                        repeat(SECONDS) { encoder.encode(ByteBuffer.wrap(bytes)) }
                        encoder.finish()
                    }
                }
                val ms = (System.nanoTime() - start) / 1_000_000
                verify(nativeFile)
                return ms
            }
            javaRun()
            nativeRun()
            val javaTimes = mutableListOf<Long>()
            val nativeTimes = mutableListOf<Long>()
            repeat(3) { iteration ->
                if (iteration % 2 == 0) {
                    javaTimes.add(javaRun())
                    nativeTimes.add(nativeRun())
                } else {
                    nativeTimes.add(nativeRun())
                    javaTimes.add(javaRun())
                }
            }
            Log.i("NativeMp3Benchmark", "javaMs=$javaTimes nativeMs=$nativeTimes javaMedianMs=${javaTimes.sorted()[1]} nativeMedianMs=${nativeTimes.sorted()[1]}")
        } finally {
            javaFile.delete()
            nativeFile.delete()
        }
    }

    private fun verify(file: File) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            assertEquals(1, extractor.trackCount)
            val format = extractor.getTrackFormat(0)
            assertEquals("audio/mpeg", format.getString(MediaFormat.KEY_MIME))
            assertEquals(RATE, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
            assertEquals(CHANNELS, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            assertTrue(abs(format.getLong(MediaFormat.KEY_DURATION) - SECONDS * 1_000_000L) < 1_000_000L)
            assertTrue(abs(file.length() * 8 / SECONDS - BITRATE * 1000L) < 15_000L)
        } finally {
            extractor.release()
        }
    }

    private companion object {
        const val RATE = 44_100
        const val CHANNELS = 2
        const val BITRATE = 192
        const val SECONDS = 5
    }
}
