/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.os.Bundle
import androidx.preference.Preference
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.preferencesearch.PreferenceSearchResultListener

class NewSettingsFragment : BasePreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            setTitle(R.string.settings_new_title)
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val screen = preferenceScreen ?: return
        val tracker = NewSettingsTracker(requireContext())
        val unseen = tracker.unseen()
        screen.removeAll()
        screen.addPreference(
            Preference(requireContext()).apply {
                isPersistent = false
                setTitle(R.string.settings_new_mark_all)
                isEnabled = unseen.isNotEmpty()
                setOnPreferenceClickListener {
                    tracker.acknowledgeAll()
                    render()
                    true
                }
            }
        )
        if (unseen.isEmpty()) {
            screen.addPreference(
                Preference(requireContext()).apply {
                    isSelectable = false
                    setTitle(R.string.settings_new_empty)
                }
            )
        }
        unseen.forEach { item ->
            screen.addPreference(
                Preference(requireContext()).apply {
                    isPersistent = false
                    title = item.title
                    summary = item.breadcrumbs
                    setOnPreferenceClickListener {
                        val listener = activity as? PreferenceSearchResultListener ?: return@setOnPreferenceClickListener false
                        if (parentFragmentManager.isStateSaved) return@setOnPreferenceClickListener false
                        tracker.acknowledge(item)
                        listener.onSearchResultClicked(item)
                        true
                    }
                }
            )
        }
    }
}
