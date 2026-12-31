package org.schabi.newpipe.player.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.PlaybackPresentationMode

class NowPlayingPanelTest {
    @Test
    fun audioAndHeadphonesUseMusicControlsWithoutAffectingNormalVideoOrBackground() {
        assertTrue(NowPlayingPanel.show(StreamType.AUDIO_STREAM, PlaybackPresentationMode.VIDEO))
        assertTrue(NowPlayingPanel.show(StreamType.VIDEO_STREAM, PlaybackPresentationMode.LISTEN_VISUALIZER))
        assertFalse(NowPlayingPanel.show(StreamType.VIDEO_STREAM, PlaybackPresentationMode.VIDEO))
        assertFalse(NowPlayingPanel.show(StreamType.AUDIO_STREAM, PlaybackPresentationMode.AUDIO_BACKGROUND))
    }
}
