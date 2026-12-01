/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.PlayerService
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DetailPlayerConnectionTest {
    @Test
    fun aRetainedServiceCanReconnectTheSamePlayerOnlyWithAnActiveQueue() {
        val service = mock(PlayerService::class.java)
        val player = mock(Player::class.java)
        `when`(service.player).thenReturn(player)
        val retired = queue("retired").apply { dispose() }
        `when`(player.playQueue).thenReturn(retired)
        assertFalse(DetailPlayerConnection.accepts(player, service, true))

        val next = queue("next")
        `when`(player.playQueue).thenReturn(next)
        assertTrue(DetailPlayerConnection.accepts(player, service, true))
        next.dispose()
    }

    @Test
    fun aRetiredServiceOrAnotherPlayerCannotReopenDismissedDetails() {
        val service = mock(PlayerService::class.java)
        val old = mock(Player::class.java)
        assertFalse(DetailPlayerConnection.accepts(old, null, true))
        assertFalse(DetailPlayerConnection.accepts(old, service, true))
        `when`(service.player).thenReturn(mock(Player::class.java))
        assertFalse(DetailPlayerConnection.accepts(old, service, true))
    }

    private fun queue(name: String) = LocalMediaPlayQueue(listOf(PlayQueueItem.radioStation(name, "https://radio.example/$name", "", false, null)), 0)
}
