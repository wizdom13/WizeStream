/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.learning

import android.content.Context
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager

object LearningMode {
    @JvmStatic
    fun isEnabled(context: Context): Boolean = isEnabled(context, ProfileManager.getActiveProfileId(context))

    @JvmStatic
    fun isEnabled(context: Context, profileId: String): Boolean = preference(
        context,
        R.string.learning_mode_key,
        false
    ) && isProfileIncluded(context, profileId)

    @JvmStatic
    fun profilePreferenceKey(profileId: String): String = "learning_profile_enabled_$profileId"

    @JvmStatic
    fun isProfileIncluded(context: Context, profileId: String): Boolean = PreferenceManager
        .getDefaultSharedPreferences(context.applicationContext)
        .getBoolean(profilePreferenceKey(profileId), true)

    @JvmStatic
    fun setProfileIncluded(context: Context, profileId: String, included: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext).edit()
            .putBoolean(profilePreferenceKey(profileId), included).apply()
        LearningReminders.initialize(context)
    }

    @JvmStatic
    fun areNotesEnabled(context: Context): Boolean = isEnabled(context) && preference(
        context,
        R.string.learning_notes_key,
        true
    )

    fun noteCollectionKey(profileId: String) = "videos_with_notes_$profileId"

    fun showsNoteCollection(context: Context, profileId: String) = PreferenceManager
        .getDefaultSharedPreferences(context.applicationContext)
        .getBoolean(noteCollectionKey(profileId), true)

    @JvmStatic
    fun isPlaylistProgressEnabled(context: Context): Boolean = isEnabled(context) && preference(
        context,
        R.string.learning_playlist_progress_key,
        true
    )

    @JvmStatic
    fun isPlaylistNavigationEnabled(context: Context): Boolean = isEnabled(context) && preference(
        context,
        R.string.learning_playlist_navigation_key,
        true
    )

    @JvmStatic
    fun isNotesSyncEnabled(context: Context): Boolean = areNotesEnabled(context) && preference(
        context,
        R.string.device_sync_learning_notes_key,
        false
    )

    @JvmStatic
    fun shouldCountBackgroundPlayback(context: Context): Boolean = isEnabled(context) && preference(
        context,
        R.string.learning_count_background_key,
        true
    )

    private fun preference(context: Context, key: Int, defaultValue: Boolean): Boolean {
        return PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
            .getBoolean(context.getString(key), defaultValue)
    }
}
