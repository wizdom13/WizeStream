package org.schabi.newpipe.player.autoplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.ProviderMusicMetadata
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class MusicAutoplayPolicyTest {
    private fun source() = StreamInfo(0, "source", "https://example.org/source", "Artist song").apply {
        category = "Music"
        duration = 240
        streamType = StreamType.VIDEO_STREAM
        uploaderUrl = "https://example.org/artist"
        musicMetadata = ProviderMusicMetadata.of("Album", 1, "Artist", "Jazz")
    }

    private fun item(id: String, title: String, length: Long) = StreamInfoItem(0, "https://example.org/$id", title, StreamType.VIDEO_STREAM).apply {
        duration = length
    }

    @Test
    fun musicRejectsLongCompilationsAndNonMusicEvenFromTheSameArtist() {
        val source = source()
        assertTrue(MusicAutoplayPolicy.isMusicSource(source))
        assertTrue(MusicAutoplayPolicy.eligible(source, item("song", "Artist jazz song", 210)))
        assertFalse(MusicAutoplayPolicy.eligible(source, item("long", "Artist music compilation", 7_200)))
        assertFalse(MusicAutoplayPolicy.eligible(source, item("podcast", "Artist podcast", 300)))
        assertFalse(MusicAutoplayPolicy.eligible(source, item("unknown", "Unrelated news", 220)))
    }
}
