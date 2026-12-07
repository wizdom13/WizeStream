/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem

class RadioPlayerNavigationTest {
    private val player = mock(Player::class.java)
    private val service = mock(PlayerService::class.java)
    private val queue = mock(PlayQueue::class.java)
    private val station = mock(PlayQueueItem::class.java)

    init {
        `when`(player.service).thenReturn(service)
        `when`(service.player).thenReturn(player)
        `when`(player.audioPlayerSelected()).thenReturn(true)
        `when`(player.playQueue).thenReturn(queue)
        `when`(queue.item).thenReturn(station)
        `when`(station.isRadio).thenReturn(true)
    }

    @Test
    fun requestKeepsTheExistingSessionAndDoesNotChangePlayback() {
        val request = requireNotNull(RadioPlayerNavigation.Request.capture("profile", player))
        assertTrue(request.isCurrent("profile"))
        assertFalse(request.isCurrent("another-profile"))
        verify(player, never()).setRecovery()
        verify(player, never()).play()
        verify(player, never()).pause()
    }

    @Test
    fun staleOrNonRadioSessionsCannotRevealTheSheet() {
        val request = requireNotNull(RadioPlayerNavigation.Request.capture("profile", player))
        val other = mock(PlayQueueItem::class.java)
        `when`(other.isRadio).thenReturn(true)
        `when`(queue.item).thenReturn(other)
        assertFalse(request.isCurrent("profile"))
        `when`(queue.item).thenReturn(station)
        `when`(service.player).thenReturn(null)
        assertFalse(request.isCurrent("profile"))
        `when`(service.player).thenReturn(player)
        `when`(queue.isDisposed).thenReturn(true)
        assertFalse(request.isCurrent("profile"))
        `when`(queue.isDisposed).thenReturn(false)
        `when`(station.isRadio).thenReturn(false)
        assertNull(RadioPlayerNavigation.Request.capture("profile", player))
        assertFalse(RadioPlayerNavigation.canOpen(null))
    }

    @Test
    fun requestTokensAreOneShotAndOnlyTheLatestCanBeConsumed() {
        val first = requireNotNull(RadioPlayerNavigation.Request.capture("profile", player))
        val second = requireNotNull(RadioPlayerNavigation.Request.capture("profile", player))
        val slot = RadioPlayerNavigation.RequestSlot()
        slot.put(first)
        slot.put(second)
        assertNull(slot.take(first.token))
        assertNull(slot.take(null))
        assertSame(second, slot.take(second.token))
        assertNull(slot.take(second.token))
        assertNotNull(first.token)
    }
}
