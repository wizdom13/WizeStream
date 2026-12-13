/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.notification

import android.app.Application
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.player.notification.NotificationConstants.ACTION_CLOSE
import org.schabi.newpipe.player.notification.NotificationConstants.ACTION_PLAY_PAUSE

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
class PlaybackNotificationPublicationTest {
    @Test
    fun updatesShareAKeyButRetiredAndReplacementPublicationsDoNot() {
        val player = PlaybackNotificationPublication()
        val first = player.ensure()
        assertSame(first, player.ensure())
        assertSame(first, player.retire())
        assertNull(player.current)
        assertNull(player.retire())
        val second = player.ensure()
        assertNotEquals(first.id, second.id)
        assertNotEquals(first.ownerToken, second.ownerToken)
        assertSame(second, player.ensure())

        val replacement = PlaybackNotificationPublication().ensure()
        assertNotEquals(first.id, replacement.id)
        assertNotEquals(second.id, replacement.id)
        assertTrue(replacement.id > 0)
    }

    @Test
    fun oldNotificationCloseAndTransportCannotTargetNewPublicationOrPlayer() {
        val oldPlayer = PlaybackNotificationPublication()
        val first = oldPlayer.ensure()
        val close = first.actionIntent("org.example.player", ACTION_CLOSE)
        val playPause = first.actionIntent("org.example.player", ACTION_PLAY_PAUSE)
        assertEquals("org.example.player", close.`package`)
        assertTrue(oldPlayer.accepts(close))
        assertTrue(oldPlayer.accepts(playPause))

        oldPlayer.retire()
        assertFalse(oldPlayer.accepts(close))
        assertFalse(oldPlayer.accepts(playPause))
        val current = oldPlayer.ensure()
        assertFalse(oldPlayer.accepts(close))
        assertTrue(oldPlayer.accepts(current.actionIntent("org.example.player", ACTION_CLOSE)))

        val replacement = PlaybackNotificationPublication()
        val replacementPublication = replacement.ensure()
        assertFalse(replacement.accepts(close))
        assertFalse(replacement.accepts(playPause))
        assertTrue(replacement.accepts(replacementPublication.actionIntent("org.example.player", ACTION_CLOSE)))
        // Legitimate existing transport commands are not discarded.
        assertTrue(replacement.accepts(Intent(ACTION_CLOSE)))
        assertTrue(replacement.accepts(Intent(ACTION_PLAY_PAUSE)))
    }
}
