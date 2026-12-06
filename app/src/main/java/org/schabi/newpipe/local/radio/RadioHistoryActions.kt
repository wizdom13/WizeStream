/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.content.Context
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ServiceSearchSupport
import org.schabi.newpipe.util.ServiceVisibility

/** Radio history stores the heard title, but its playable URL is the live station. */
internal object RadioHistoryActions {
    @JvmStatic
    fun show(
        fragment: Fragment,
        manager: FragmentManager,
        profileId: String,
        title: String,
        playStation: Runnable,
        delete: Runnable
    ) {
        val context = fragment.requireContext()
        fun current() = fragment.isResumed && fragment.view != null && !manager.isStateSaved &&
            ProfileManager.getActiveProfileId(context) == profileId
        if (!current()) return
        val query = RadioTrackMetadata.clean(title)
        val targets = searchTargets(context, profileId)
        val options = buildList {
            add(R.string.radio_history_play_station to playStation)
            if (query != null && targets.isNotEmpty()) {
                add(
                    R.string.radio_history_search_song to Runnable {
                        if (current()) chooseService(fragment, manager, profileId, query)
                    }
                )
            }
            add(R.string.delete to delete)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setItems(options.map { context.getString(it.first) }.toTypedArray()) { _, index ->
                if (current()) options[index].second.run()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun chooseService(fragment: Fragment, manager: FragmentManager, profileId: String, query: String) {
        val context = fragment.requireContext()
        val targets = searchTargets(context, profileId)
        if (targets.isEmpty()) return
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.radio_history_search_song)
            .setItems(targets.map { it.name }.toTypedArray()) { _, index ->
                if (!fragment.isResumed || fragment.view == null || manager.isStateSaved ||
                    ProfileManager.getActiveProfileId(context) != profileId
                ) {
                    return@setItems
                }
                val selected = targets[index]
                if (searchTargets(context, profileId).any { it.serviceId == selected.serviceId }) {
                    NavigationHelper.openSearchFragment(manager, selected.serviceId, query)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun searchTargets(context: Context, profileId: String): List<ServiceVisibility.Entry> = eligibleRadioSearchTargets(ServiceVisibility.getEntries(context, profileId)) {
        ServiceSearchSupport.supportsSearch(it) && KidsMode.isSearchAllowed(context, it)
    }
}

internal fun eligibleRadioSearchTargets(
    entries: List<ServiceVisibility.Entry>,
    canSearch: (Int) -> Boolean
): List<ServiceVisibility.Entry> = entries.asSequence()
    .filter { it.isVisible && it.isAvailable && !it.isYoutubeMusic }
    .filter { canSearch(it.serviceId) }
    .distinctBy { it.serviceId }
    .toList()
