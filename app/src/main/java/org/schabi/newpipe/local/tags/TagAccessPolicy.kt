/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.content.Context
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.util.AiSListContentHelper

/**
 * Fail closed until observation aggregation can faithfully apply all active content
 * blocking and AiSList policies. Never ask the user to disable protection.
 */
internal object TagAccessPolicy {
    fun permits(context: Context): Boolean {
        if (IncognitoMode.isEnabled(context) || KidsMode.isEnabled(context)) return false
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (!prefs.getBoolean(context.getString(R.string.content_blocking_enabled_key), true)) return true
        val blocked = listOf(R.string.blocked_videos_key, R.string.blocked_channels_key)
            .any { !prefs.getStringSet(context.getString(it), emptySet()).isNullOrEmpty() }
        val rules = listOf(R.string.blocked_keywords_key, R.string.content_regex_rules_key)
            .any { !prefs.getString(context.getString(it), "").isNullOrBlank() }
        return !blocked && !rules && !AiSListContentHelper.isActive(context)
    }
}
