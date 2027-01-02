/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.playlist.smart

import android.app.Application
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.learning.LearningMode
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SmartPlaylistRulesTest {
    @Test fun roundTripAndDeletionRemainProfileScoped() {
        val context = RuntimeEnvironment.getApplication()
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        val first = SmartPlaylistRules(context, "00000000-0000-0000-0000-000000000000")
        val second = SmartPlaylistRules(context, "00000000-0000-0000-0000-000000000001")
        val rule = SmartPlaylistRule(name = "Lessons", watch = 2, maxMinutes = 20, channels = listOf(7), learningOnly = true)
        first.save(rule)
        second.save(rule.copy(name = "Other"))
        assertEquals(rule, first.read().single())
        first.delete(rule.id)
        assertEquals(emptyList<SmartPlaylistRule>(), first.read())
        assertEquals("Other", second.read().single().name)
    }

    @Test fun invalidDurationAndWatchStateAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { SmartPlaylistRule.parse(SmartPlaylistRule(name = "Invalid", maxMinutes = -1).json()) }
        assertThrows(IllegalArgumentException::class.java) { SmartPlaylistRule.parse(SmartPlaylistRule(name = "Invalid", watch = 7).json()) }
    }

    @Test fun noteCollectionFollowsProfileVisibilityAndPrivacy() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit().clear().commit()
        assertFalse(VideosWithNotesDialog.available(context))
        prefs.edit().putBoolean(context.getString(R.string.learning_mode_key), true).commit()
        assertTrue(VideosWithNotesDialog.available(context))
        val key = LearningMode.noteCollectionKey(ProfileManager.getActiveProfileId(context))
        prefs.edit().putBoolean(key, false).commit()
        assertFalse(VideosWithNotesDialog.available(context))
        assertTrue(LearningMode.showsNoteCollection(context, "other"))
        prefs.edit().remove(key).commit()
        IncognitoMode.setEnabled(context, true)
        try {
            assertFalse(VideosWithNotesDialog.available(context))
        } finally {
            IncognitoMode.setEnabled(context, false)
        }
        prefs.edit().putBoolean(context.getString(R.string.learning_notes_key), false).commit()
        assertFalse(VideosWithNotesDialog.available(context))
    }

    @Test fun removingAnotherProfileDoesNotExposeItsUnscopedNotes() {
        val context = RuntimeEnvironment.getApplication()
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        assertTrue(ProfileManager.hasOnlyOriginalProfile(context))
        val second = requireNotNull(ProfileManager.createProfile(context, "Second"))
        assertFalse(ProfileManager.hasOnlyOriginalProfile(context))
        assertTrue(ProfileManager.setActiveProfile(context, ProfileManager.DEFAULT_PROFILE_ID))
        assertTrue(ProfileManager.deleteProfile(context, second.id))
        assertFalse(ProfileManager.hasOnlyOriginalProfile(context))
    }
}
