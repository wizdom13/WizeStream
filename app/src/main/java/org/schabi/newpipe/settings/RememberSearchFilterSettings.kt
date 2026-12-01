/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.widget.Toast
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import org.schabi.newpipe.R
import org.schabi.newpipe.fragments.list.search.RememberedSearchFilters
import org.schabi.newpipe.profiles.ProfileManager

object RememberSearchFilterSettings {
    @JvmStatic
    fun bind(fragment: BasePreferenceFragment) {
        val context = fragment.requireContext()
        val profileId = ProfileManager.getActiveProfileId(context)
        val toggle = fragment.requirePreference<SwitchPreferenceCompat>(R.string.remember_search_filters_key)
        val clear = fragment.requirePreference<Preference>(R.string.clear_remembered_search_filters_key)
        toggle.isPersistent = false
        toggle.isChecked = RememberedSearchFilters.isEnabled(context, profileId)
        toggle.setOnPreferenceChangeListener { _, enabled ->
            if (ProfileManager.getActiveProfileId(context) != profileId) return@setOnPreferenceChangeListener false
            RememberedSearchFilters.setEnabled(context, profileId, enabled as Boolean)
            true
        }
        clear.isEnabled = RememberedSearchFilters.hasRemembered(context, profileId)
        clear.setOnPreferenceClickListener {
            if (ProfileManager.getActiveProfileId(context) == profileId) {
                RememberedSearchFilters.clearRemembered(context, profileId)
                clear.isEnabled = false
                Toast.makeText(context, R.string.remembered_search_filters_cleared, Toast.LENGTH_SHORT).show()
            }
            true
        }
    }
}
