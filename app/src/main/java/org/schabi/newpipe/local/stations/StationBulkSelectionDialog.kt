/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.stations

import android.content.Context
import android.content.DialogInterface
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R

/** Select the current filtered snapshot; no write is performed until explicit confirmation. */
internal object StationBulkSelectionDialog {
    fun create(
        context: Context,
        labels: Array<String>,
        initial: Int,
        save: Boolean,
        confirm: (BooleanArray) -> Unit
    ): AlertDialog {
        val selected = BooleanArray(labels.size)
        if (initial in selected.indices) selected[initial] = true
        var count = if (initial in selected.indices) 1 else 0
        fun update(dialog: AlertDialog) {
            dialog.setTitle(context.getString(R.string.station_bulk_selected, count))
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled = count > 0
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setText(
                if (count == selected.size) R.string.subscription_clear_selection else R.string.subscription_select_all
            )
        }
        val picker = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.station_bulk_selected, count))
            .setMultiChoiceItems(labels, selected) { dialog, index, checked ->
                if (selected[index] != checked) {
                    selected[index] = checked
                    count += if (checked) 1 else -1
                } else {
                    // AlertController may update the supplied array before invoking this listener.
                    count = selected.count { it }
                }
                update(dialog as AlertDialog)
            }
            .setPositiveButton(if (save) R.string.station_bulk_save else R.string.station_bulk_unsave) { _, _ ->
                if (count > 0) confirm(selected.copyOf())
            }
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.subscription_select_all, null)
            .create()
        picker.setOnShowListener {
            update(picker)
            picker.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
                val check = count != selected.size
                selected.fill(check)
                count = if (check) selected.size else 0
                selected.indices.forEach { picker.listView.setItemChecked(it, check) }
                update(picker)
            }
        }
        return picker
    }
}
