/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.schabi.newpipe.download.OfflineDownloadMetadata
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.ProviderMusicMetadata
import org.schabi.newpipe.extractor.stream.StreamInfo

class Mp3DownloadTagsTest {
    @Test
    fun convertedMusicWritesStandardFramesAndRetainsSource() {
        val info = StreamInfo(ServiceList.SoundCloud.serviceId, "id", "https://example.test/track", "Track").apply {
            uploaderName = "Uploader"
            musicMetadata = ProviderMusicMetadata.of("Album", 5, "Actual artist", "Jazz")
        }
        val output = ByteArrayOutputStream()
        Mp3DownloadTags.write(output, info, null)
        val frames = frames(output.toByteArray())
        assertEquals("Track", frames["TIT2"])
        assertEquals("Actual artist", frames["TPE1"])
        assertEquals("Album", frames["TALB"])
        assertEquals("Jazz", frames["TCON"])
        assertEquals("5", frames["TRCK"])
        assertEquals("Source\u0000https://example.test/track", frames["WXXX"])
    }

    @Test
    fun restoredMissionCanUsePersistedFieldsWithoutLiveExtractor() {
        val snapshot = OfflineDownloadMetadata(
            service = ServiceList.Bandcamp.serviceId, source = "https://example.test/track", title = "Title",
            uploader = "Uploader", durationMillis = 3000, kind = 'a', partial = false, chapters = emptyList(),
            sourceMusicMetadata = ProviderMusicMetadata.of("Release", 2, "Artist", "Rock")
        )
        val out = ByteArrayOutputStream()
        Mp3DownloadTags.write(out, null, snapshot)
        assertEquals("Artist", frames(out.toByteArray())["TPE1"])
        assertEquals("Release", frames(out.toByteArray())["TALB"])
        assertEquals("2", frames(out.toByteArray())["TRCK"])
    }

    @Test
    fun genericVideoCategoriesAreNotConvertedToMusicGenres() {
        val info = StreamInfo(ServiceList.YouTube.serviceId, "id", "https://example.test/video", "Video").apply {
            uploaderName = "Channel"
            category = "Education"
        }
        val out = ByteArrayOutputStream()
        Mp3DownloadTags.write(out, info, null)
        val result = frames(out.toByteArray())
        assertEquals("Channel", result["TPE1"])
        assertFalse(result.containsKey("TCON"))
        assertFalse(result.containsKey("TALB"))
    }

    private fun frames(bytes: ByteArray): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var offset = 10
        while (offset < bytes.size) {
            val id = String(bytes, offset, 4, Charsets.US_ASCII)
            val size = (offset + 4 until offset + 8).fold(0) { value, index -> (value shl 7) or (bytes[index].toInt() and 127) }
            result[id] = String(bytes, offset + 11, size - 1, Charsets.UTF_8)
            offset += 10 + size
        }
        return result
    }
}
