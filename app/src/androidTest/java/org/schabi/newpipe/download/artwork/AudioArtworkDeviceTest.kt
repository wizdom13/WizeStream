/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download.artwork

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.streams.io.SharpStream
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.get.AudioArtworkFinalizer
import us.shandian.giga.get.DownloadMission
import us.shandian.giga.io.FileStream

class AudioArtworkDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun platformReaderFindsOriginalCoverAndUnchangedAudioMetadataInBothFormats() {
        withDirectory { directory ->
            for (format in listOf("mp3", "m4a")) {
                val input = File(directory, "source.$format").apply { writeBytes(fixture("tone.$format")) }
                val output = File(directory, "tagged.$format")
                val cover = fixture("cover.png")
                assertTrue(AudioArtworkTags.embed(input, output, format, AudioArtwork(cover, "image/png")))
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(output.path)
                    assertArrayEquals(cover, retriever.embeddedPicture)
                    assertEquals("Artwork fixture", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE))
                    assertEquals("WizeStream tests", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST))
                    assertTrue(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() > 0)
                } finally {
                    retriever.release()
                }
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(output.path)
                    assertTrue((0 until extractor.trackCount).any { extractor.getTrackFormat(it).getString("mime")!!.startsWith("audio/") })
                } finally {
                    extractor.release()
                }
                assertEquals(1200 to 720, DownloadArtworkImages.dimensions(AudioArtwork(cover, "image/png")))
            }
        }
    }

    @Suppress("DEPRECATION")
    @Test
    fun platformReaderFindsConvertedWebpArtworkInBothAudioFormats() {
        val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888)
        val webp = try {
            bitmap.eraseColor(Color.argb(128, 32, 128, 224))
            ByteArrayOutputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.WEBP, 100, it))
                it.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
        val converted = DownloadArtworkImageDecoder.decode(webp, "image/webp") { false }!!
        assertEquals("image/png", converted.mimeType)
        assertEquals(32 to 24, DownloadArtworkImages.dimensions(converted))
        withDirectory { directory ->
            for (format in listOf("mp3", "m4a")) {
                val input = File(directory, "source.$format").apply { writeBytes(fixture("tone.$format")) }
                val output = File(directory, "converted.$format")
                assertTrue(AudioArtworkTags.embed(input, output, format, converted))
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(output.path)
                    assertArrayEquals(converted.bytes, retriever.embeddedPicture)
                    assertEquals("Artwork fixture", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE))
                    assertTrue(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() > 0)
                } finally {
                    retriever.release()
                }
            }
        }
    }

    @Test
    fun finalStageWorksThroughDirectAndContentUrisWithoutAnOnlineArtworkRequest() {
        withDirectory { directory ->
            for ((index, format) in listOf("mp3", "m4a").withIndex()) {
                val output = File(directory, "finished.$format").apply { writeBytes(fixture("tone.$format")) }
                val uri = if (index == 0) Uri.fromFile(output) else FileProvider.getUriForFile(context, "${context.packageName}.provider", output)
                val storage = StoredFileHelper(context, null, uri, "audio")
                assertEquals(index == 0, storage.isDirect)
                val cover = fixture("cover.jpg")
                val mission = mission(directory, storage, format, cover)
                AudioArtworkFinalizer.finish(mission)
                assertTrue(mission.isFinished)
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(output.path)
                    assertArrayEquals(cover, retriever.embeddedPicture)
                } finally {
                    retriever.release()
                }
                assertTrue(File(directory, "artwork").listFiles().orEmpty().isEmpty())
            }
        }
    }

    @Test
    fun failedDestinationWriteRestoresAudioAndInterruptedJournalRecoversOnRetry() {
        withDirectory { directory ->
            val bytes = fixture("tone.mp3")
            val output = File(directory, "rollback.mp3").apply { writeBytes(bytes) }
            var failOnce = true
            val storage = object : StoredFileHelper(context, null, Uri.fromFile(output), "audio") {
                override fun openAndTruncateStream(): SharpStream {
                    if (!failOnce) return super.openAndTruncateStream()
                    failOnce = false
                    return object : FileStream(output) {
                        init {
                            setLength(0)
                        }
                        override fun write(buffer: ByteArray, offset: Int, count: Int) {
                            super.write(buffer, offset, minOf(16, count))
                            throw IOException("controlled output failure")
                        }
                    }
                }
            }
            val failed = mission(directory, storage, "mp3", fixture("cover.png"))
            AudioArtworkFinalizer.finish(failed)
            assertTrue(failed.isFinished)
            assertArrayEquals(bytes, output.readBytes())

            val recovering = mission(directory, StoredFileHelper(context, null, Uri.fromFile(output), "audio"), "mp3", null)
            val work = File(directory, "artwork").apply { mkdirs() }
            File(work, recovering.metadata.name + ".original").writeBytes(bytes)
            File(work, recovering.metadata.name + ".writing").writeText(recovering.storage.uri.toString())
            output.writeBytes(byteArrayOf(1, 2, 3))
            AudioArtworkFinalizer.finish(recovering)
            assertTrue(recovering.isFinished)
            assertArrayEquals(bytes, output.readBytes())
            assertTrue(work.listFiles().orEmpty().isEmpty())
        }
    }

    @Test
    fun coverCapturedBeforeConversionSurvivesAChangeOfAudioContainer() {
        withDirectory { directory ->
            val original = File(directory, "source.m4a").apply { writeBytes(fixture("tone.m4a")) }
            val converted = File(directory, "converted.mp3")
            val cover = fixture("cover.png")
            assertTrue(AudioArtworkTags.embed(original, converted, "m4a", AudioArtwork(cover, "image/png")))
            val mission = mission(directory, StoredFileHelper(context, null, Uri.fromFile(converted), "audio"), "mp3", null)
            mission.artworkRequest.capturedSourceCover = false
            AudioArtworkFinalizer.captureSourceCover(mission)
            assertArrayEquals(cover, mission.artworkRequest.sourceCover!!.bytes)
            // Existing conversion/demux produces a new container; the captured source cover remains.
            converted.writeBytes(fixture("tone.mp3"))
            AudioArtworkFinalizer.finish(mission)
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(converted.path)
                assertArrayEquals(cover, retriever.embeddedPicture)
            } finally {
                retriever.release()
            }
        }
    }

    @Test
    fun cancellingAfterTheFinalWriteDeletesOrRestoresTheFileWithoutRecreatingIt() {
        withDirectory { directory ->
            for (alsoDeleteFile in listOf(true, false)) {
                val bytes = fixture("tone.mp3")
                val output = File(directory, "cancel-$alsoDeleteFile.mp3").apply { writeBytes(bytes) }
                lateinit var download: DownloadMission
                var firstWrite = true
                val storage = object : StoredFileHelper(context, null, Uri.fromFile(output), "audio") {
                    override fun getStream(): SharpStream {
                        assertTrue("Opening must be atomic with mission cancellation", Thread.holdsLock(download))
                        return super.getStream()
                    }

                    override fun openAndTruncateStream(): SharpStream {
                        assertTrue("Truncation must be atomic with mission cancellation", Thread.holdsLock(download))
                        if (!firstWrite) return super.openAndTruncateStream()
                        firstWrite = false
                        return object : FileStream(output) {
                            init {
                                setLength(0)
                            }

                            override fun close() {
                                super.close()
                                // Cancel exactly after writing and before output verification.
                                download.cancel(alsoDeleteFile)
                            }
                        }
                    }
                }
                download = mission(directory, storage, "mp3", fixture("cover.png"))
                AudioArtworkFinalizer.finish(download)
                assertFalse("Cancelled artwork must not publish completion", download.isFinished)
                if (alsoDeleteFile) assertFalse(output.exists()) else assertArrayEquals(bytes, output.readBytes())
                assertTrue(File(directory, "artwork").listFiles().orEmpty().isEmpty())
            }
        }
    }

    @Test
    fun cancellationDuringOriginalVerificationStopsReadingBeforeAnyDestinationWrite() {
        withDirectory { directory ->
            val bytes = fixture("tone.mp3")
            val output = File(directory, "cancel-verification.mp3").apply { writeBytes(bytes) }
            lateinit var download: DownloadMission
            var opens = 0
            var verificationReads = 0
            var writes = 0
            val storage = object : StoredFileHelper(context, null, Uri.fromFile(output), "audio") {
                override fun getStream(): SharpStream {
                    opens++
                    // Existing-cover inspection, original copy, then original verification.
                    if (opens != 3) return super.getStream()
                    return object : FileStream(output) {
                        override fun read(buffer: ByteArray): Int {
                            verificationReads++
                            return super.read(buffer).also { download.cancel(false) }
                        }
                    }
                }

                override fun openAndTruncateStream(): SharpStream {
                    writes++
                    return super.openAndTruncateStream()
                }
            }
            download = mission(directory, storage, "mp3", fixture("cover.png"))
            AudioArtworkFinalizer.finish(download)
            assertEquals(1, verificationReads)
            assertEquals(0, writes)
            assertFalse(download.isFinished)
            assertArrayEquals(bytes, output.readBytes())
            assertTrue(File(directory, "artwork").listFiles().orEmpty().isEmpty())
        }
    }

    @Test
    fun directMp3TextFinalizationWorksWithoutArtworkOptIn() {
        withDirectory { directory ->
            val original = fixture("tone.mp3")
            val end = 10 + (6..9).fold(0) { size, index -> (size shl 7) or (original[index].toInt() and 127) }
            val audio = original.copyOfRange(end, original.size)
            val output = File(directory, "direct.mp3").apply { writeBytes(audio) }
            val storage = StoredFileHelper(context, null, Uri.fromFile(output), "audio")
            val download = mission(directory, storage, "mp3", null).apply {
                artworkRequest = DownloadArtworkRequest(
                    "mp3",
                    arrayListOf(),
                    false,
                    linkedMapOf("TIT2" to "Source title", "TALB" to "Source album", "TRCK" to "4")
                )
            }
            AudioArtworkFinalizer.finish(download)
            assertTrue(download.isFinished)
            assertArrayEquals(audio, output.readBytes().takeLast(audio.size).toByteArray())
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(output.path)
                assertEquals("Source title", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE))
                assertEquals("Source album", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM))
                assertEquals("4", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER))
            } finally {
                reader.release()
            }
        }
    }

    @Test
    fun artworkSelectionUsesActualResolutionAndKeepsOriginalBytesAfterFailures() {
        val small = AudioArtwork(fixture("cover.png"), "image/png")
        val large = AudioArtwork(fixture("cover.jpg"), "image/jpeg")
        val loaded = mutableListOf<String>()
        val selected = DownloadArtworkImages.chooseBest(listOf("missing", "small", "malformed", "large"), { false }) { candidate ->
            loaded += candidate
            when (candidate) {
                "missing" -> throw IOException("unavailable image")
                "small" -> small
                "malformed" -> AudioArtwork(byteArrayOf(1, 2, 3), "image/png")
                else -> large
            }
        }
        assertEquals(4, loaded.size)
        assertArrayEquals(large.bytes, selected!!.bytes)
        assertEquals(1600 to 900, DownloadArtworkImages.dimensions(selected))
        val cancelled = DownloadArtworkImages.chooseBest(listOf("unused"), { true }) { throw AssertionError("Cancelled work must not fetch an image") }
        assertEquals(null, cancelled)
    }

    private fun mission(directory: File, storage: StoredFileHelper, format: String, cover: ByteArray?): DownloadMission = DownloadMission(arrayOf("https://example.invalid/audio"), storage, 'a', null).apply {
        current = urls.size
        metadata = File(directory, "pending-${System.nanoTime()}")
        artworkRequest = DownloadArtworkRequest(format, arrayListOf()).apply {
            capturedSourceCover = true
            sourceCover = cover?.let { AudioArtwork(it, if (it[0].toInt() and 255 == 255) "image/jpeg" else "image/png") }
        }
    }
    private fun fixture(name: String): ByteArray = Base64.decode(InstrumentationRegistry.getInstrumentation().context.assets.open("audio-artwork/$name.base64").use { it.readBytes() }, Base64.DEFAULT)
    private fun withDirectory(block: (File) -> Unit) {
        val directory = File(context.cacheDir, "update/artwork-${System.nanoTime()}").apply { mkdirs() }
        try {
            block(directory)
        } finally {
            directory.deleteRecursively()
        }
    }
}
