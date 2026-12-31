/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.actions

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ListView
import androidx.fragment.app.Fragment
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager

/** Uses the same short-lived, profile-scoped undo entries as the dialog. */
class RecentActionsFragment : Fragment() {
    private val refresh = Runnable { render() }
    private var shown: List<UndoHistory.Summary>? = null
    private var owner: String? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = ListView(inflater.context)

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val list = view as? ListView ?: return
        if (!isResumed) return
        list.removeCallbacks(refresh)
        val profile = ProfileManager.getActiveProfileId(list.context)
        val entries = RecentUndoActions.snapshot(profile)
        if (entries != shown || owner != profile) {
            owner = profile
            shown = entries
            val labels = entries.map { getString(R.string.recent_action_undo, it.title) }
                .ifEmpty { listOf(getString(R.string.recent_actions_empty)) }
            list.adapter = ArrayAdapter(list.context, android.R.layout.simple_list_item_1, labels)
            list.isEnabled = entries.isNotEmpty()
            list.setOnItemClickListener { _, _, index, _ ->
                entries.getOrNull(index)?.let {
                    RecentActionsDialog.undo(this, profile, it.id, ::render)
                    render()
                }
            }
        }
        list.postDelayed(refresh, 1000)
    }

    override fun onPause() {
        view?.removeCallbacks(refresh)
        shown = null
        (view as? ListView)?.adapter = null
        super.onPause()
    }
}
