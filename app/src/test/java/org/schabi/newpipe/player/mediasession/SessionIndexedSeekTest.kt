/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasession

import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem

class SessionIndexedSeekTest {
    private val player = mock(Player::class.java)
    private val engine = mock(ExoPlayer::class.java)
    private val queue = mock(PlayQueue::class.java)
    private val current = mock(PlayQueueItem::class.java)
    private val other = mock(PlayQueueItem::class.java)

    init {
        `when`(player.playQueue).thenReturn(queue)
        `when`(player.getExoPlayer()).thenReturn(engine)
        `when`(player.currentItem).thenReturn(current)
        `when`(queue.size()).thenReturn(2)
        `when`(queue.index).thenReturn(0)
        `when`(queue.getItem(0)).thenReturn(current)
        `when`(queue.getItem(1)).thenReturn(other)
        `when`(engine.currentMediaItemIndex).thenReturn(0)
    }

    @Test
    fun currentItemZeroSeekDoesNotResetToDefaultFirst() {
        assertTrue(SessionIndexedSeek.handle(player, 0, 0))
        verify(player).seekTo(0)
        verify(player, never()).selectQueueItem(current)
    }

    @Test
    fun anotherItemKeepsPositionOnItsOwnQueueOccurrence() {
        assertTrue(SessionIndexedSeek.handle(player, 1, 12_345))
        verify(queue).setRecovery(1, 12_345)
        verify(player).selectQueueItem(other)
        verify(player, never()).seekTo(12_345)
    }

    @Test
    fun defaultSelectionAndInvalidIndexesKeepExistingBehavior() {
        assertTrue(SessionIndexedSeek.handle(player, 1, C.TIME_UNSET))
        verify(player).selectQueueItem(other)
        verify(queue, never()).setRecovery(1, C.TIME_UNSET)
        assertFalse(SessionIndexedSeek.handle(player, 2, 0))
    }
}
