/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import androidx.media3.common.VideoSize
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.ui.FullscreenOrientationPolicy.VideoContentOrientation.LANDSCAPE
import org.schabi.newpipe.player.ui.FullscreenOrientationPolicy.VideoContentOrientation.PORTRAIT
import org.schabi.newpipe.player.ui.FullscreenOrientationPolicy.VideoContentOrientation.UNKNOWN

class FullscreenVideoOrientationTest {
    @Test
    fun orientationMatchesDisplayedGeometryIncludingPixelShape() {
        // Media3 reports already-rotated dimensions on API 21+.
        assertEquals(PORTRAIT, FullscreenVideoOrientation.classify(VideoSize(720, 1280)))
        assertEquals(LANDSCAPE, FullscreenVideoOrientation.classify(VideoSize(1920, 1080)))
        assertEquals(PORTRAIT, FullscreenVideoOrientation.classify(VideoSize(1920, 1080, 0.4f)))
        assertEquals(LANDSCAPE, FullscreenVideoOrientation.classify(VideoSize(1080, 1920, 2.5f)))
        assertEquals(UNKNOWN, FullscreenVideoOrientation.classify(VideoSize.UNKNOWN))
    }

    @Test
    fun rawGeometryHandlesUnappliedRotationBeforeClassification() {
        assertEquals(PORTRAIT, FullscreenOrientationPolicy.classifyDisplayedAspectRatio(PlayerVideoGeometry.calculate(1920, 1080, 90, 1f)))
        assertEquals(LANDSCAPE, FullscreenOrientationPolicy.classifyDisplayedAspectRatio(PlayerVideoGeometry.calculate(1080, 1920, 270, 1f)))
    }

    @Test
    fun explicitFullscreenUsesRetainedDecoderSizeWithoutAnAttachedVideoUi() {
        val player = mock(Player::class.java)
        val queue = mock(PlayQueue::class.java)
        val item = mock(PlayQueueItem::class.java)
        `when`(item.serviceId).thenReturn(0)
        `when`(item.url).thenReturn("portrait")
        `when`(player.currentItem).thenReturn(item)
        `when`(player.playQueue).thenReturn(queue)
        `when`(queue.item).thenReturn(item)
        `when`(player.knownVideoSizeForCurrentItem("0:portrait")).thenReturn(VideoSize(720, 1280))
        assertEquals(PORTRAIT, FullscreenVideoOrientation.forCurrentItem(player))

        `when`(queue.item).thenReturn(mock(PlayQueueItem::class.java))
        assertEquals(UNKNOWN, FullscreenVideoOrientation.forCurrentItem(player))
    }
}
