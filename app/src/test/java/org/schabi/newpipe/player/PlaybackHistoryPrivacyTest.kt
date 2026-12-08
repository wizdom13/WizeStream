/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.app.Application
import androidx.preference.PreferenceManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.player.playqueue.PlayQueue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PlaybackHistoryPrivacyTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(context)

    @Test
    fun queueStartedPrivateRemainsPrivateAfterLeavingIncognitoAndRebinding() {
        IncognitoMode.setEnabled(context, true)
        val privacy = PlaybackHistoryPrivacy(preferences)
        val queue = mock(PlayQueue::class.java)
        try {
            privacy.bind(queue)
            IncognitoMode.setEnabled(context, false)
            privacy.bind(queue)
            assertTrue(privacy.isPrivate(queue))
            val next = mock(PlayQueue::class.java)
            privacy.bind(next)
            assertFalse(privacy.isPrivate(next))
            assertTrue(privacy.isPrivate(queue))
        } finally {
            privacy.close()
            IncognitoMode.setEnabled(context, false)
        }
    }

    @Test
    fun briefIncognitoToggleRetiresAnAlreadyPlayingQueue() {
        IncognitoMode.setEnabled(context, false)
        val privacy = PlaybackHistoryPrivacy(preferences)
        val queue = mock(PlayQueue::class.java)
        try {
            assertTrue(privacy.isPrivate(queue))
            privacy.bind(queue)
            assertFalse(privacy.isPrivate(queue))
            IncognitoMode.setEnabled(context, true)
            IncognitoMode.setEnabled(context, false)
            assertTrue(privacy.isPrivate(queue))
            privacy.bind(queue)
            assertTrue(privacy.isPrivate(queue))
        } finally {
            privacy.close()
            IncognitoMode.setEnabled(context, false)
        }
    }
}
