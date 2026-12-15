/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.recovery

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.PlayerIntentType
import org.schabi.newpipe.player.PlayerService
import org.schabi.newpipe.player.PlayerType
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.SerializedCache

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class QuickPlaybackRequestsTest {
    @Test
    fun oneShotAuthorizationRejectsPrivacyProfileAndLockChangesAtEveryBoundary() {
        val context: Context = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit().clear().commit()
        val kids = context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE)
        kids.edit().clear().commit()
        val keyguard = requireNotNull(context.getSystemService(KeyguardManager::class.java))
        shadowOf(keyguard).setIsDeviceLocked(false)
        val first = ProfileManager.getActiveProfileId(context)
        val cache = SerializedCache.getInstance()
        try {
            val request = requireNotNull(QuickPlaybackRequests.begin(context))
            assertNull(QuickPlaybackRequests.claim(context, "wrong-token"))
            val claimed = requireNotNull(QuickPlaybackRequests.claim(context, request.token))
            assertEquals(first, claimed.profileId)
            assertNull(QuickPlaybackRequests.claim(context, request.token))
            val intent = playerIntent(context)
            assertTrue(QuickPlaybackRequests.attach(context, claimed, intent))

            val wrong = Intent(intent).putExtra(Player.PLAY_QUEUE_KEY, "wrong-cache-key")
            assertFalse(QuickPlaybackRequests.acceptPlayerIntent(context, wrong))
            assertTrue(QuickPlaybackRequests.acceptPlayerIntent(context, intent))
            assertFalse(QuickPlaybackRequests.acceptPlayerIntent(context, intent))
            cache.take(requireNotNull(intent.getStringExtra(Player.PLAY_QUEUE_KEY)), PlayQueue::class.java)

            val beforeSwitch = requireNotNull(QuickPlaybackRequests.begin(context))
            val second = requireNotNull(ProfileManager.createProfile(context, "Other")).id
            assertFalse(QuickPlaybackRequests.current(context, beforeSwitch))
            assertNull(QuickPlaybackRequests.claim(context, beforeSwitch.token))
            assertEquals(second, ProfileManager.getActiveProfileId(context))
            assertTrue(ProfileManager.setActiveProfile(context, first))

            val beforePrivate = requireNotNull(QuickPlaybackRequests.begin(context))
            val privateOwner = requireNotNull(QuickPlaybackRequests.claim(context, beforePrivate.token))
            val privateIntent = playerIntent(context)
            assertTrue(QuickPlaybackRequests.attach(context, privateOwner, privateIntent))
            IncognitoMode.setEnabled(context, true)
            assertNull(QuickPlaybackRequests.begin(context))
            IncognitoMode.setEnabled(context, false)
            assertFalse(QuickPlaybackRequests.acceptPlayerIntent(context, privateIntent))
            assertNull(cache.get(requireNotNull(privateIntent.getStringExtra(Player.PLAY_QUEUE_KEY)), PlayQueue::class.java))

            // Model delayed preference listeners. Even with the current revision and
            // recovery generation, an earlier privacy session cannot dispatch audio.
            val current = requireNotNull(QuickPlaybackRequests.begin(context))
            assertTrue(QuickPlaybackRequests.current(context, current))
            val stale = current.copy(publicSession = privateOwner.publicSession)
            assertFalse(QuickPlaybackRequests.current(context, stale))
            val staleIntent = playerIntent(context)
            assertFalse(QuickPlaybackRequests.attach(context, stale, staleIntent))
            assertNull(cache.get(requireNotNull(staleIntent.getStringExtra(Player.PLAY_QUEUE_KEY)), PlayQueue::class.java))

            val beforeLock = requireNotNull(QuickPlaybackRequests.begin(context))
            shadowOf(keyguard).setIsDeviceLocked(true)
            assertNull(QuickPlaybackRequests.claim(context, beforeLock.token))
            shadowOf(keyguard).setIsDeviceLocked(false)

            kids.edit().putStringSet("profiles", setOf(first)).commit()
            assertNull(QuickPlaybackRequests.begin(context))
            kids.edit().clear().commit()
            prefs.edit().putBoolean(QueueRecovery.ENABLED_KEY, false).commit()
            assertNull(QuickPlaybackRequests.begin(context))
            assertTrue(QuickPlaybackRequests.acceptPlayerIntent(context, Intent()))
        } finally {
            cache.clear()
            prefs.edit().clear().commit()
            kids.edit().clear().commit()
        }
    }

    private fun playerIntent(context: Context): Intent {
        val queue = LocalMediaPlayQueue(
            listOf(PlayQueueItem.localMedia("Track", "content://media/external/audio/media/1", 60, null, null, null, "audio/mpeg", 1, false, null)),
            0
        )
        return NavigationHelper.getPlayerIntent(context, PlayerService::class.java, queue, PlayerIntentType.AllOthers)
            .putExtra(Player.PLAYER_TYPE, PlayerType.AUDIO)
            .putExtra(QueueRecovery.RESTORE_EXTRA, true)
    }
}
