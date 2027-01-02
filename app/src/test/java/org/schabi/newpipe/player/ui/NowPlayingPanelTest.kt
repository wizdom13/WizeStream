package org.schabi.newpipe.player.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.PlaybackPresentationMode

class NowPlayingPanelTest {
    @Test
    fun reservesASquareBesideOrAboveControlsAndFallsBackInCompactWindows() {
        val wide = requireNotNull(NowPlayingPanel.coverSpace(360, 202, 120, 12, 196))
        assertFalse(wide.stacked)
        assertTrue(wide.side + 196 + 48 <= wide.width)
        val tall = requireNotNull(NowPlayingPanel.coverSpace(360, 640, 150, 12, 196))
        assertTrue(tall.stacked)
        assertTrue(tall.side + 150 + 36 <= tall.height)
        assertTrue(NowPlayingPanel.coverSpace(232, 144, 120, 12, 196) == null)
    }

    @Test
    fun audioAndHeadphonesUseMusicControlsWithoutAffectingNormalVideoOrBackground() {
        assertTrue(NowPlayingPanel.show(StreamType.AUDIO_STREAM, PlaybackPresentationMode.VIDEO))
        assertTrue(NowPlayingPanel.show(StreamType.VIDEO_STREAM, PlaybackPresentationMode.LISTEN_VISUALIZER))
        assertFalse(NowPlayingPanel.show(StreamType.VIDEO_STREAM, PlaybackPresentationMode.VIDEO))
        assertFalse(NowPlayingPanel.show(StreamType.AUDIO_STREAM, PlaybackPresentationMode.AUDIO_BACKGROUND))
    }
}
