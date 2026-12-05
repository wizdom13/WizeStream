package org.schabi.newpipe.player.ui

import androidx.media3.common.VideoSize
import java.util.Optional
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.playqueue.PlayQueueItem

class PopupVideoSizingTest {
    @Test
    fun portraitVideoFillsItsWindowWithoutSidebars() {
        val size = PopupVideoSizing.fit(320, 1080, 2000, 180, 9f / 16f)
        assertEquals(320, size.width)
        assertEquals(569, size.height)
    }

    @Test
    fun shortDisplayShrinksBothDimensionsInsteadOfCropping() {
        val size = PopupVideoSizing.fit(400, 900, 400, 180, 9f / 16f)
        assertTrue(size.width <= 225)
        assertTrue(size.height <= 400)
        assertTrue(size.width > 0 && size.height > 0)
    }

    @Test
    fun landscapeAndMissingRatioUseTheExistingDefaultWindow() {
        assertEquals(
            PopupVideoSizing.fit(320, 1080, 2000, 180, 16f / 9f),
            PopupVideoSizing.fit(320, 1080, 2000, 180, Float.NaN)
        )
        assertEquals(180, PopupVideoSizing.fit(320, 1080, 2000, 180, 16f / 9f).height)
    }

    @Test
    fun smallestPopupKeepsSeparateTouchRowsWithoutChangingItsPreferredWidth() {
        assertEquals(PopupVideoSizing.Size(150, 96), PopupVideoSizing.fit(150, 1080, 2000, 150, 16f / 9f, 96))
        assertEquals(PopupVideoSizing.Size(180, 101), PopupVideoSizing.fit(180, 1080, 2000, 150, 16f / 9f, 96))
        assertEquals(PopupVideoSizing.Size(150, 267), PopupVideoSizing.fit(150, 1080, 2000, 150, 9f / 16f, 96))
        assertTrue(PopupVideoSizing.fit(150, 150, 80, 150, 16f / 9f, 96).height <= 80)
    }

    @Test
    fun retainedPortraitSizeRestoresWindowWithoutAnotherDecoderSizeEvent() {
        val player = mock(Player::class.java)
        val item = mock(PlayQueueItem::class.java)
        val portrait = VideoSize(90, 160)
        `when`(player.currentItem).thenReturn(item)
        `when`(player.currentStreamInfo).thenReturn(Optional.empty())
        `when`(item.serviceId).thenReturn(0)
        `when`(item.url).thenReturn("portrait")
        `when`(player.knownVideoSizeForCurrentItem("0:portrait")).thenReturn(portrait)

        val restored = requireNotNull(PopupVideoSizing.retainedVideoSize(player))
        assertSame(portrait, restored)
        val ratio = PlayerVideoGeometry.calculate(restored.width, restored.height, restored.unappliedRotationDegrees, restored.pixelWidthHeightRatio)
        assertEquals(PopupVideoSizing.Size(320, 569), PopupVideoSizing.fit(320, 1080, 2000, 180, ratio))

        `when`(item.url).thenReturn("different")
        assertNull(PopupVideoSizing.retainedVideoSize(player))
        `when`(player.currentItem).thenReturn(null)
        assertNull(PopupVideoSizing.retainedVideoSize(player))
    }

    @Test
    fun sphericalVideoDoesNotRestoreItsEncodedFrameAspectRatio() {
        val player = mock(Player::class.java)
        val item = mock(PlayQueueItem::class.java)
        val info = mock(StreamInfo::class.java)
        `when`(player.currentItem).thenReturn(item)
        `when`(item.serviceId).thenReturn(0)
        `when`(item.url).thenReturn("spherical")
        `when`(player.currentStreamInfo).thenReturn(Optional.of(info))
        `when`(info.isSpherical).thenReturn(true)
        `when`(player.knownVideoSizeForCurrentItem("0:spherical")).thenReturn(VideoSize(90, 160))
        assertNull(PopupVideoSizing.retainedVideoSize(player))
    }
}
