/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R

/** UI submission policy only; sync, imports and existing background work remain independent. */
object IncognitoSavingPolicy {
    const val KEY = "incognito_block_saving_actions"

    @JvmStatic
    fun blocksSaving(preferences: SharedPreferences): Boolean = IncognitoMode.isEnabled(preferences) &&
        preferences.getBoolean(KEY, false)

    /** Call on the main thread before accepting a new user-initiated save. */
    @JvmStatic
    fun allowUserSave(context: Context): Boolean {
        if (!blocksSaving(PreferenceManager.getDefaultSharedPreferences(context))) return true
        Toast.makeText(context, R.string.incognito_saving_unavailable, Toast.LENGTH_SHORT).show()
        return false
    }
}
