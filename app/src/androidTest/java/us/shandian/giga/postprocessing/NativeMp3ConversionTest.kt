/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.ProviderMusicMetadata
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.get.DownloadMission

@RunWith(AndroidJUnit4::class)
class NativeMp3ConversionTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun convertsAacDownloadAndPreservesMusicMetadata() = withFixture { directory ->
        val source = File(directory, "audio.m4a")
        val assetContext = InstrumentationRegistry.getInstrumentation().context
        source.writeBytes(
            Base64.decode(assetContext.assets.open("audio-artwork/tone.m4a.base64").use { it.readBytes() }, Base64.DEFAULT)
        )
        val duration = audioDuration(source, "audio/mp4a-latm")
        val info = info()
        val processor = Postprocessing.getAlgorithm(Postprocessing.ALGORITHM_MP3_FROM_AUDIO, arrayOf("192"), info)
        val mission = DownloadMission(arrayOf(info.url), storage(source), 'a', processor)
        val required = InstrumentationRegistry.getArguments().getString("nativeMp3CandidateRequired") == "true"
        if (required) assertTrue(BuildConfig.NATIVE_MP3_CANDIDATE)
        processor.setTemporalDir(directory)
        try {
            processor.run(mission)
            assertEquals(DownloadMission.ERROR_NOTHING, mission.errCode)
            assertEquals(source.length(), mission.length)
            assertEquals(source.length(), mission.done)
            assertTrue(abs(audioDuration(source, "audio/mpeg") - duration) <= 500_000)
            val frames = tags(source.readBytes())
            assertEquals("Fixture title", frames["TIT2"])
            assertEquals("Fixture artist", frames["TPE1"])
            assertEquals("Fixture album", frames["TALB"])
            assertEquals("Jazz", frames["TCON"])
            assertEquals("3", frames["TRCK"])
            assertEquals("Source\u0000https://example.test/track", frames["WXXX"])
            assertEquals(listOf(source.name), directory.list().orEmpty().toList())
        } finally {
            processor.cleanupTemporalDir()
        }
    }

    @Test
    fun cancellationDuringDecodeKeepsOriginalDownload() = withFixture { directory ->
        val source = File(directory, "audio.wav")
        val original = wav()
        source.writeBytes(original)
        val info = info()
        val processor = Postprocessing.getAlgorithm(Postprocessing.ALGORITHM_MP3_FROM_AUDIO, arrayOf("192"), info)
        val mission = object : DownloadMission(arrayOf(info.url), storage(source), 'a', processor) {
            override fun isCancellationRequested(): Boolean = super.isCancellationRequested() || done > 0
        }
        processor.setTemporalDir(directory)
        try {
            assertThrows(InterruptedIOException::class.java) { processor.run(mission) }
            assertTrue("Cancellation should occur after decoder progress", mission.done > 0)
            assertArrayEquals(original, source.readBytes())
            assertEquals(listOf(source.name), directory.list().orEmpty().toList())
        } finally {
            processor.cleanupTemporalDir()
        }
    }

    private fun storage(file: File) = StoredFileHelper(context, null, Uri.fromFile(file), "mp3-test")

    private fun info() = StreamInfo(ServiceList.SoundCloud.serviceId, "fixture", "https://example.test/track", "Fixture title").apply {
        duration = 3
        uploaderName = "Fixture uploader"
        musicMetadata = ProviderMusicMetadata.of("Fixture album", 3, "Fixture artist", "Jazz")
    }

    private fun audioDuration(file: File, mime: String): Long {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == mime }
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            val buffer = ByteBuffer.allocate(64 * 1024)
            var samples = 0
            while (extractor.readSampleData(buffer, 0) >= 0) {
                samples++
                if (!extractor.advance()) break
            }
            assertTrue("Expected readable audio frames", samples > 0)
            return format.getLong(MediaFormat.KEY_DURATION)
        } finally {
            extractor.release()
        }
    }

    private fun tags(bytes: ByteArray): Map<String, String> {
        assertEquals("ID3", String(bytes, 0, 3, Charsets.US_ASCII))
        fun size(start: Int) = (start until start + 4).fold(0) { value, index -> (value shl 7) or (bytes[index].toInt() and 127) }
        val end = 10 + size(6)
        var offset = 10
        val result = linkedMapOf<String, String>()
        while (offset < end) {
            val id = String(bytes, offset, 4, Charsets.US_ASCII)
            val length = size(offset + 4)
            result[id] = String(bytes, offset + 11, length - 1, Charsets.UTF_8)
            offset += 10 + length
        }
        return result
    }

    private fun wav(): ByteArray {
        val rate = 44_100
        val samples = rate * 3
        val size = samples * 2
        val data = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
        data.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2)
        data.putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        repeat(samples) { data.putShort((sin(it * 2.0 * Math.PI * 440 / rate) * 16_000).toInt().toShort()) }
        return data.array()
    }

    private fun withFixture(run: (File) -> Unit) {
        val directory = File(context.cacheDir, "native-mp3-conversion-${System.nanoTime()}").apply { mkdirs() }
        try {
            run(directory)
        } finally {
            directory.deleteRecursively()
        }
    }
}
