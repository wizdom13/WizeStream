/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in host-only benchmark; uses the production encoder without adding an APK dependency. */
class Mp3EncoderBenchmarkTest {
    @Test
    fun compareJavaAndNativeLameOnIdenticalPcm() {
        assumeTrue("Set WIZESTREAM_MP3_BENCHMARK=1 to run", System.getenv("WIZESTREAM_MP3_BENCHMARK") == "1")
        val seconds = System.getenv("WIZESTREAM_MP3_BENCHMARK_SECONDS")?.toIntOrNull() ?: 180
        require(seconds in 5..180)
        val ffmpeg = System.getenv("FFMPEG") ?: "ffmpeg"
        val ffprobe = System.getenv("FFPROBE") ?: "ffprobe"
        val directory = Files.createTempDirectory("wizestream-mp3-benchmark").toFile()
        try {
            val pcm = File(directory, "fixture.pcm")
            val javaOutput = File(directory, "java.mp3")
            val nativeOutput = File(directory, "native.mp3")
            val log = File(directory, "tool.log")
            generatePcm(pcm, seconds)
            println("MP3 benchmark: host=${System.getProperty("os.arch")} Java=${System.getProperty("java.version")} seconds=$seconds rate=$SAMPLE_RATE channels=$CHANNELS bitrate=$BITRATE")
            println(command(log, ffmpeg, "-version").lineSequence().first())
            val javaTimes = mutableListOf<Long>()
            val nativeTimes = mutableListOf<Long>()
            fun runJava() {
                val elapsed = elapsedMillis { encodeJava(pcm, javaOutput) }
                verify(ffprobe, log, javaOutput, seconds)
                javaTimes.add(elapsed)
            }
            fun runNative() {
                val elapsed = elapsedMillis {
                    command(
                        log, ffmpeg, "-y", "-nostdin", "-hide_banner", "-loglevel", "error",
                        "-f", "s16le", "-ar", SAMPLE_RATE.toString(), "-ac", CHANNELS.toString(),
                        "-i", pcm.path, "-c:a", "libmp3lame", "-b:a", "${BITRATE}k",
                        "-compression_level", "7", "-joint_stereo", "1", "-write_xing", "0",
                        "-id3v2_version", "0", nativeOutput.path
                    )
                }
                verify(ffprobe, log, nativeOutput, seconds)
                nativeTimes.add(elapsed)
            }
            // Warm both implementations before measuring, then alternate the order.
            runJava()
            runNative()
            javaTimes.clear()
            nativeTimes.clear()
            repeat(3) { index ->
                if (index % 2 == 0) {
                    runJava()
                    runNative()
                } else {
                    runNative()
                    runJava()
                }
            }
            val javaMedian = javaTimes.sorted()[1]
            val nativeMedian = nativeTimes.sorted()[1]
            println("MP3 benchmark results: javaMs=$javaTimes nativeMs=$nativeTimes javaMedianMs=$javaMedian nativeMedianMs=$nativeMedian")
            // This is a measurement, not a speed assertion or an Android-device comparison.
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun generatePcm(file: File, seconds: Int) {
        val random = Random(1709)
        val block = ByteBuffer.allocate(SAMPLE_RATE * CHANNELS * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        file.outputStream().buffered().use { output ->
            repeat(seconds) { second ->
                block.clear()
                val envelope = (second % 7 + 3) / 10.0
                repeat(SAMPLE_RATE) { frame ->
                    val t = frame.toDouble() / SAMPLE_RATE
                    val left = (sin(2.0 * Math.PI * 220 * t) * 9000 + sin(2.0 * Math.PI * 733 * t) * 4000 + random.nextInt(-1000, 1001)) * envelope
                    val right = (sin(2.0 * Math.PI * 330 * t) * 9000 + sin(2.0 * Math.PI * 997 * t) * 4000 + random.nextInt(-1000, 1001)) * envelope
                    block.putShort(left.toInt().toShort())
                    block.putShort(right.toInt().toShort())
                }
                output.write(block.array())
            }
        }
    }

    private fun encodeJava(pcm: File, outputFile: File) {
        outputFile.outputStream().buffered(128 * 1024).use { output ->
            JavaLamePcmEncoder(SAMPLE_RATE, CHANNELS, BITRATE, output).use { encoder ->
                pcm.inputStream().buffered().use { input ->
                    val buffer = ByteArray(4096 * CHANNELS * Short.SIZE_BYTES)
                    while (true) {
                        var count = 0
                        while (count < buffer.size) {
                            val read = input.read(buffer, count, buffer.size - count)
                            if (read < 0) break
                            check(read > 0)
                            count += read
                        }
                        if (count == 0) break
                        check(count % (CHANNELS * Short.SIZE_BYTES) == 0)
                        encoder.encode(ByteBuffer.wrap(buffer, 0, count))
                    }
                }
                encoder.finish()
            }
        }
    }

    private fun verify(ffprobe: String, log: File, output: File, seconds: Int) {
        val fields = command(
            log, ffprobe, "-v", "error", "-select_streams", "a:0", "-show_entries",
            "stream=codec_name,sample_rate,channels:format=duration,bit_rate",
            "-of", "default=noprint_wrappers=1", output.path
        ).lineSequence().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        assertEquals("mp3", fields["codec_name"])
        assertEquals(SAMPLE_RATE.toString(), fields["sample_rate"])
        assertEquals(CHANNELS.toString(), fields["channels"])
        assertTrue("Unexpected MP3 duration", abs(requireNotNull(fields["duration"]).toDouble() - seconds) < 1.0)
        assertTrue("Unexpected MP3 bitrate", abs(requireNotNull(fields["bit_rate"]).toLong() - BITRATE * 1000L) < 10_000)
    }

    private fun command(log: File, vararg arguments: String): String {
        val process = ProcessBuilder(*arguments).redirectErrorStream(true).redirectOutput(log).start()
        try {
            check(process.waitFor(180, TimeUnit.SECONDS)) { "Benchmark subprocess timed out" }
            val result = log.readText()
            check(process.exitValue() == 0) { "Benchmark subprocess failed: ${result.take(2000)}" }
            return result
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private fun elapsedMillis(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start) / 1_000_000
    }

    companion object {
        private const val SAMPLE_RATE = 44_100
        private const val CHANNELS = 2
        private const val BITRATE = 192
    }
}
