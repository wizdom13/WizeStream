/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.bookmark

import android.content.Context
import android.view.View
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.function.IntConsumer
import org.schabi.newpipe.R
import org.schabi.newpipe.database.LocalItem
import org.schabi.newpipe.database.playlist.PlaylistMetadataEntry
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.local.LibraryServiceScope
import org.schabi.newpipe.profiles.ProfileManager

/** Filters the overview without changing a saved playlist's contents, cover, counts or order. */
object PlaylistServiceFilter {
    @JvmStatic
    fun includes(item: LocalItem, serviceId: Int): Boolean = serviceId == LibraryServiceScope.ALL_SERVICES || when (item) {
        is PlaylistRemoteEntity -> item.serviceId == serviceId
        is PlaylistMetadataEntry -> serviceId in services(item)
        is PlaylistStreamEntry -> item.streamEntity.serviceId == serviceId
        else -> false
    }

    fun services(item: PlaylistMetadataEntry): Set<Int> = item.serviceIdsCsv.orEmpty().split(',').mapNotNull(String::toIntOrNull).toSet()

    @JvmStatic
    fun bindMixedLabel(view: TextView, item: PlaylistMetadataEntry) {
        val mixed = services(item).size > 1
        view.text = if (mixed) view.context.getString(R.string.playlist_services_mixed) else ""
        view.visibility = if (mixed) View.VISIBLE else View.INVISIBLE
    }

    @JvmStatic
    fun bind(root: View, profileId: String, selection: Int, onSelected: IntConsumer) {
        val button = root.findViewById<MaterialButton>(R.id.playlist_service_filter)
        val context = root.context
        val currentLabel = selectedLabel(context)
        val allLabel = context.getString(R.string.subscription_service_all)
        button.text = if (selection == LibraryServiceScope.ALL_SERVICES) allLabel else currentLabel
        button.setOnClickListener {
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.library_service_filter)
                .setSingleChoiceItems(
                    arrayOf(selectedLabel(context), allLabel),
                    if (selection == LibraryServiceScope.ALL_SERVICES) 1 else 0
                ) { dialog, which ->
                    dialog.dismiss()
                    if (button.isAttachedToWindow && ProfileManager.getActiveProfileId(context) == profileId) {
                        onSelected.accept(if (which == 1) LibraryServiceScope.ALL_SERVICES else LibraryServiceScope.FOLLOW_SELECTED)
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun selectedLabel(context: Context): String {
        val serviceId = LibraryServiceScope.resolve(context, LibraryServiceScope.FOLLOW_SELECTED).serviceId
        val name = ServiceList.getById(serviceId)?.serviceInfo?.name
            ?: context.getString(R.string.subscription_service_unavailable, serviceId)
        return context.getString(R.string.library_service_selected_name, name)
    }
}
