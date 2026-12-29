/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.get.DownloadMission

/** Explicit physical-device benchmark of the production postprocessor, not a default CI test. */
@RunWith(AndroidJUnit4::class)
class NativeMp3PhysicalBenchmarkTest {
    @Test
    fun benchmarkActualDownloadConversion() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("nativeMp3PhysicalBenchmark") == "true")
        val seconds = (args.getString("nativeMp3BenchmarkSeconds") ?: "30").toInt()
        require(seconds == 30 || seconds == 292)
        val backend = requireNotNull(args.getString("nativeMp3BenchmarkBackend"))
        val runId = requireNotNull(args.getString("nativeMp3BenchmarkRun"))
        val commit = requireNotNull(args.getString("nativeMp3BenchmarkCommit"))
        assertTrue(backend in listOf("java", "native"))
        assertTrue(runId.matches(Regex("[0-9-]+")))
        assertTrue(commit.matches(Regex("[a-f0-9]{40}")))
        val abi = Build.SUPPORTED_ABIS.first()
        assertTrue("An ARM device is required", abi == "arm64-v8a" || abi == "armeabi-v7a")
        assertTrue("Emulators are not physical-device evidence", !Build.FINGERPRINT.startsWith("generic") && !Build.MODEL.contains("sdk_gphone", true))
        val native = backend == "native"
        assertEquals(native, BuildConfig.NATIVE_MP3_CANDIDATE)
        Mp3PcmEncoders.create(RATE, CHANNELS, BITRATE, ByteArrayOutputStream(), native).use {
            assertEquals(native, it is NativeLamePcmEncoder)
        }

        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.cacheDir, "physical-mp3-${System.nanoTime()}").apply { mkdirs() }
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        fun thermal(): Any = if (Build.VERSION.SDK_INT >= 29) power.currentThermalStatus else JSONObject.NULL
        val trials = org.json.JSONArray()
        val file = File(directory, "fixture.wav")
        val times = mutableListOf<Long>()
        val fractions = org.json.JSONArray()
        Log.i(TAG, "BEGIN $runId")
        try {
            repeat(4) { trial ->
                writeWav(file, seconds)
                val info = StreamInfo(0, "fixture", "https://example.invalid/fixture", "MP3 benchmark").apply { duration = seconds.toLong() }
                val processor = Postprocessing.getAlgorithm(Postprocessing.ALGORITHM_MP3_FROM_AUDIO, arrayOf(BITRATE.toString()), info)
                val storage = StoredFileHelper(context, null, Uri.fromFile(file), "physical-mp3-test")
                val mission = DownloadMission(arrayOf(info.url), storage, 'a', processor)
                processor.setTemporalDir(directory)
                try {
                    val before = thermal()
                    val started = System.nanoTime()
                    processor.run(mission)
                    val elapsed = (System.nanoTime() - started) / 1_000_000L
                    val after = thermal()
                    trials.put(
                        JSONObject()
                            .put("warmup", trial == 0)
                            .put("elapsedMs", elapsed)
                            .put("thermalBefore", before)
                            .put("thermalAfter", after)
                    )
                    assertEquals(DownloadMission.ERROR_NOTHING, mission.errCode)
                    assertEquals(file.length(), mission.length)
                    verify(file, seconds)
                    fractions.put(org.json.JSONArray(Mp3ToneVerification.verify(file, CHANNELS, seconds)))
                    if (trial > 0) times.add(elapsed)
                } finally {
                    processor.cleanupTemporalDir()
                }
            }
            val result = JSONObject()
                .put("commit", commit)
                .put("backend", backend)
                .put("model", Build.MODEL)
                .put("sdk", Build.VERSION.SDK_INT)
                .put("abi", abi)
                .put("seconds", seconds)
                .put("input", "PCM16 WAV")
                .put("conversions", trials)
                .put("sampleRate", RATE)
                .put("channels", CHANNELS)
                .put("bitrateKbps", BITRATE)
                .put("trialsMs", org.json.JSONArray(times))
                .put("decodedToneEnergyFractions", fractions)
                .put("medianMs", times.sorted()[1])
            Log.i(TAG, "RESULT $runId $result")
            Log.i(TAG, "END $runId")
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun writeWav(file: File, seconds: Int) {
        val samples = RATE * seconds
        val frameSize = CHANNELS * 2
        val size = samples * frameSize
        val data = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
        data.putInt(16).putShort(1).putShort(CHANNELS.toShort()).putInt(RATE).putInt(RATE * frameSize)
        data.putShort(frameSize.toShort()).putShort(16).put("data".toByteArray()).putInt(size)
        // Both tones complete an integral number of cycles in one second.
        val block = ByteBuffer.allocate(RATE * frameSize).order(ByteOrder.LITTLE_ENDIAN)
        repeat(RATE) { sample ->
            block.putShort((sin(2 * Math.PI * sample * 220 / RATE) * 9000).toInt().toShort())
            block.putShort((sin(2 * Math.PI * sample * 330 / RATE) * 9000).toInt().toShort())
        }
        file.outputStream().buffered().use { output ->
            output.write(data.array())
            repeat(seconds) { output.write(block.array()) }
        }
    }

    private fun verify(file: File, seconds: Int) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            assertEquals(1, extractor.trackCount)
            val format = extractor.getTrackFormat(0)
            assertEquals("audio/mpeg", format.getString(MediaFormat.KEY_MIME))
            assertEquals(CHANNELS, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            assertEquals(RATE, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
            assertTrue(abs(format.getLong(MediaFormat.KEY_DURATION) - seconds * 1_000_000L) < 500_000L)
            assertTrue(abs(file.length() * 8 / seconds - BITRATE * 1000L) < 15_000L)
        } finally {
            extractor.release()
        }
    }

    private companion object {
        const val TAG = "NativeMp3PhysicalBenchmark"
        const val RATE = 44_100
        const val CHANNELS = 2
        const val BITRATE = 192
    }
}
