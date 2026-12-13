/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.bookmark

import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.function.Consumer
import org.schabi.newpipe.R
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity
import org.schabi.newpipe.profiles.ProfileManager

object BookmarkBulkRemoval {
    @JvmStatic
    fun show(
        fragment: Fragment,
        visible: List<PlaylistRemoteEntity>,
        profileId: String,
        initialId: Long?,
        remove: Consumer<List<Long>>
    ) {
        val context = fragment.requireContext()
        val entries = visible.filter { it.profileId == profileId }.distinctBy { it.uid }
        if (entries.isEmpty()) {
            MaterialAlertDialogBuilder(context)
                .setMessage(R.string.bookmark_bulk_empty)
                .setPositiveButton(R.string.ok, null)
                .show()
            return
        }
        val selected = BooleanArray(entries.size) { entries[it].uid == initialId }
        fun canRemove() = fragment.isResumed && fragment.view != null &&
            ProfileManager.getActiveProfileId(context) == profileId

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.bookmark_bulk_remove)
            .setMultiChoiceItems(entries.map { it.orderingName ?: it.url.orEmpty() }.toTypedArray(), selected) { _, index, checked ->
                selected[index] = checked
            }
            .setNeutralButton(R.string.subscription_select_all, null)
            .setPositiveButton(R.string.delete, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val check = !selected.all { it }
                entries.indices.forEach { index ->
                    selected[index] = check
                    dialog.listView.setItemChecked(index, check)
                }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val ids = entries.filterIndexed { index, _ -> selected[index] }.map { it.uid }
                if (ids.isNotEmpty() && canRemove()) {
                    MaterialAlertDialogBuilder(context)
                        .setMessage(context.getString(R.string.bookmark_bulk_confirm, ids.size))
                        .setPositiveButton(R.string.delete) { _, _ ->
                            if (canRemove()) {
                                remove.accept(ids)
                                dialog.dismiss()
                            }
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                }
            }
        }
        dialog.show()
    }
}
