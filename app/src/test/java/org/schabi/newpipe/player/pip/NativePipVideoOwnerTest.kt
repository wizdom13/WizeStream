/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.pip

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem

class NativePipVideoOwnerTest {
    private class Fixture {
        val player = mock(Player::class.java)
        val queue = mock(PlayQueue::class.java)
        val current = mock(PlayQueueItem::class.java)

        init {
            `when`(player.videoPlayerSelected()).thenReturn(true)
            `when`(player.playQueue).thenReturn(queue)
            `when`(player.currentItem).thenReturn(current)
            `when`(queue.item).thenReturn(current)
            `when`(current.isSameItem(current)).thenReturn(true)
            `when`(current.streamType).thenReturn(StreamType.VIDEO_STREAM)
        }

        fun eligible(dismissed: Boolean = false): Boolean = NativePipVideoOwner.isEligible(player, dismissed)
    }

    @Test
    fun dismissingAStillRunningVideoImmediatelyRevokesPipEligibility() {
        val f = Fixture()
        assertTrue(f.eligible())
        assertFalse(f.eligible(dismissed = true))
        assertTrue(f.eligible())
    }

    @Test
    fun localAudioCannotEnterPipThroughAStaleMainVideoPresentation() {
        val f = Fixture()
        for (type in listOf(StreamType.AUDIO_STREAM, StreamType.AUDIO_LIVE_STREAM, StreamType.POST_LIVE_AUDIO_STREAM)) {
            `when`(f.current.streamType).thenReturn(type)
            assertFalse(f.eligible())
        }
        `when`(f.current.streamType).thenReturn(StreamType.LIVE_STREAM)
        assertTrue(f.eligible())
    }

    @Test
    fun missingOrRetiredPlaybackOwnerCannotEnterPip() {
        val f = Fixture()
        `when`(f.queue.isDisposed).thenReturn(true)
        assertFalse(f.eligible())
        `when`(f.queue.isDisposed).thenReturn(false)
        `when`(f.player.exoPlayerIsNull()).thenReturn(true)
        assertFalse(f.eligible())
        `when`(f.player.exoPlayerIsNull()).thenReturn(false)
        `when`(f.player.currentItem).thenReturn(null)
        assertFalse(f.eligible())
        `when`(f.player.currentItem).thenReturn(f.current)
        `when`(f.current.isSameItem(f.current)).thenReturn(false)
        assertFalse(f.eligible())
    }
}
