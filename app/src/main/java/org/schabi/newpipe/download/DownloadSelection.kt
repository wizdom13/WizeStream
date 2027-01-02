/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download

import android.text.format.Formatter
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.R
import org.schabi.newpipe.download.imports.ImportedDownload
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper
import us.shandian.giga.get.FinishedMission
import us.shandian.giga.get.MetadataOnlyFinishedMission
import us.shandian.giga.service.DownloadManager

internal object DownloadSelection {
    internal fun selected(rows: List<FinishedMission>, checked: BooleanArray) = rows.filterIndexed { i, row ->
        checked[i] && row !is MetadataOnlyFinishedMission && DownloadPlayback.canPlay(row)
    }

    @JvmStatic
    fun show(fragment: Fragment, iterator: DownloadManager.MissionIterator, manager: DownloadManager, refresh: Runnable) {
        val context = fragment.requireContext()
        val owner = fragment.viewLifecycleOwner
        val profile = ProfileManager.getActiveProfileId(context)
        fun valid() = fragment.isAdded && profile == ProfileManager.getActiveProfileId(context)
        fun message(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        val rows = (0 until iterator.oldListSize).mapNotNull { iterator.getItem(it).mission as? FinishedMission }
            .filter { it !is MetadataOnlyFinishedMission && DownloadPlayback.canPlay(it) && it.storage != null }
            .distinctBy { it.storage.uri }
        if (rows.isEmpty()) return message(context.getString(R.string.download_selection_empty))
        val checked = BooleanArray(rows.size)

        fun apply(items: List<FinishedMission>, delete: Boolean) {
            owner.lifecycleScope.launch {
                val available = withContext(Dispatchers.IO) {
                    items.filter { item ->
                        runCatching {
                            val file = item.storage ?: return@filter false
                            if (!file.existsAsFile() || item.length > 0 && file.length() != item.length) return@filter false
                            if (delete) {
                                synchronized(manager) {
                                    if (item is ImportedDownload || KidsMode.requiresParentAccess(context) ||
                                        profile != ProfileManager.getActiveProfileId(context) ||
                                        manager.finishedMissionsSnapshot.none { it === item }
                                    ) {
                                        return@filter false
                                    }
                                    manager.deleteMission(item, true)
                                    !file.existsAsFile()
                                }
                            } else {
                                file.stream.use { it.read() >= 0 }
                            }
                        }.getOrDefault(false)
                    }
                }
                if (!valid()) return@launch
                if (available.size < items.size) message(context.getString(R.string.download_selection_skipped, items.size - available.size))
                if (delete) {
                    refresh.run()
                } else {
                    val queue = available.mapNotNull(DownloadPlayback::localItem)
                    if (queue.isNotEmpty()) NavigationHelper.playOnMainPlayer(context, LocalMediaPlayQueue(queue, 0), false)
                }
            }
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.select_downloads)
            .setMultiChoiceItems(rows.map { it.displayName ?: it.title.orEmpty() }.toTypedArray(), checked) { dialog, index, value ->
                checked[index] = value
                val enabled = checked.any { it }
                (dialog as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = enabled
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = enabled
            }
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.play) { _, _ -> if (valid()) apply(selected(rows, checked), false) }
            .setNeutralButton(R.string.delete) { _, _ ->
                val items = selected(rows, checked)
                if (!valid() || KidsMode.requiresParentAccess(context)) return@setNeutralButton
                if (items.any { it is ImportedDownload }) {
                    message(context.getString(R.string.download_selection_imported))
                    return@setNeutralButton
                }
                val size = Formatter.formatFileSize(context, items.sumOf { it.length.coerceAtLeast(0) })
                MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.delete_downloaded_files)
                    .setMessage(context.getString(R.string.download_selection_delete, items.size, size))
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.delete) { _, _ -> if (valid()) apply(items, true) }
                    .show()
            }.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = false
    }
}
