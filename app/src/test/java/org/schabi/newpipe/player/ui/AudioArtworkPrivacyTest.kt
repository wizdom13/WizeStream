package org.schabi.newpipe.player.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.PlaybackPresentationMode

class AudioArtworkPrivacyTest {
    @Test
    fun coversOnlyAudioAndListenModeWhenEnabled() {
        val video = PlaybackPresentationMode.VIDEO
        val headphones = PlaybackPresentationMode.LISTEN_VISUALIZER
        assertTrue(AudioArtworkPrivacy.shouldCover(true, StreamType.AUDIO_STREAM, video))
        assertTrue(AudioArtworkPrivacy.shouldCover(true, StreamType.VIDEO_STREAM, headphones))
        assertFalse(AudioArtworkPrivacy.shouldCover(false, StreamType.AUDIO_STREAM, headphones))
        assertFalse(AudioArtworkPrivacy.shouldCover(true, StreamType.VIDEO_STREAM, video))
        assertFalse(AudioArtworkPrivacy.shouldCover(true, null, video))
    }
}
