/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Application
import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class QuickFilterVisibilityPreferencesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun collapseStateIsScopedAndClearedWithItsOwner() {
        val first = ProfileManager.getActiveProfileId(context)
        QuickFilterVisibilityPreferences.setHistoryCollapsed(context, first, true)
        QuickFilterVisibilityPreferences.setPlaylistCollapsed(context, first, 3L, true)
        QuickFilterVisibilityPreferences.setPlaylistCollapsed(context, first, 4L, true)
        assertTrue(QuickFilterVisibilityPreferences.historyCollapsed(context, first))
        assertTrue(QuickFilterVisibilityPreferences.playlistCollapsed(context, first, 3L))
        assertFalse(QuickFilterVisibilityPreferences.playlistCollapsed(context, first, 5L))

        val second = requireNotNull(ProfileManager.createProfile(context, "Second")).id
        assertFalse(QuickFilterVisibilityPreferences.historyCollapsed(context, second))
        assertFalse(QuickFilterVisibilityPreferences.playlistCollapsed(context, second, 3L))
        QuickFilterVisibilityPreferences.setPlaylistCollapsed(context, second, 3L, true)
        QuickFilterVisibilityPreferences.setHistoryCollapsed(context, first, false)
        assertTrue(QuickFilterVisibilityPreferences.historyCollapsed(context, first))

        QuickFilterVisibilityPreferences.clearPlaylist(context, first, 3L)
        assertFalse(QuickFilterVisibilityPreferences.playlistCollapsed(context, first, 3L))
        assertTrue(QuickFilterVisibilityPreferences.playlistCollapsed(context, first, 4L))
        QuickFilterVisibilityPreferences.clearProfile(context, first)
        assertFalse(QuickFilterVisibilityPreferences.historyCollapsed(context, first))
        assertFalse(QuickFilterVisibilityPreferences.playlistCollapsed(context, first, 4L))
        assertTrue(QuickFilterVisibilityPreferences.playlistCollapsed(context, second, 3L))
    }

    @Test
    fun privateSessionDoesNotChangePersistentVisibility() {
        val profile = ProfileManager.getActiveProfileId(context)
        QuickFilterVisibilityPreferences.setHistoryCollapsed(context, profile, true)
        IncognitoMode.setEnabled(context, true)
        try {
            QuickFilterVisibilityPreferences.setHistoryCollapsed(context, profile, false)
            QuickFilterVisibilityPreferences.setPlaylistCollapsed(context, profile, 3L, true)
            assertTrue(QuickFilterVisibilityPreferences.historyCollapsed(context, profile))
            assertFalse(QuickFilterVisibilityPreferences.playlistCollapsed(context, profile, 3L))
        } finally {
            IncognitoMode.setEnabled(context, false)
        }
        QuickFilterVisibilityPreferences.setHistoryCollapsed(context, profile, false)
        assertFalse(QuickFilterVisibilityPreferences.historyCollapsed(context, profile))
    }

    @Test
    fun tvChannelsStartCompactButRespectExplicitExpansion() {
        val profile = ProfileManager.getActiveProfileId(context)
        assertTrue(QuickFilterVisibilityPreferences.remoteCollapsed(context, profile, 0, channel = true, tv = true))
        assertFalse(QuickFilterVisibilityPreferences.remoteCollapsed(context, profile, 0, channel = false, tv = true))
        QuickFilterVisibilityPreferences.setRemoteCollapsed(context, profile, 0, true, false)
        assertFalse(QuickFilterVisibilityPreferences.remoteCollapsed(context, profile, 0, channel = true, tv = true))
    }

    @Test
    fun remotePresentationIsScopedByProfileServiceAndSurfaceAndPrivateChangesAreTransient() {
        val profile = ProfileManager.getActiveProfileId(context)
        QuickFilterVisibilityPreferences.setRemoteCollapsed(context, profile, 0, false, true)
        assertTrue(QuickFilterVisibilityPreferences.remoteCollapsed(context, profile, 0, false))
        assertFalse(QuickFilterVisibilityPreferences.remoteCollapsed(context, profile, 0, true))
        assertFalse(QuickFilterVisibilityPreferences.remoteCollapsed(context, profile, 1, false))
        IncognitoMode.setEnabled(context, true)
        try {
            QuickFilterVisibilityPreferences.setRemoteCollapsed(context, profile, 0, false, false)
            assertTrue(QuickFilterVisibilityPreferences.remoteCollapsed(context, profile, 0, false))
        } finally {
            IncognitoMode.setEnabled(context, false)
        }
        QuickFilterVisibilityPreferences.clearProfile(context, profile)
        assertFalse(QuickFilterVisibilityPreferences.remoteCollapsed(context, profile, 0, false))
    }
}
