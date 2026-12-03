/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import androidx.work.Data
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R

class HistoryImportPreviewDialog : DialogFragment() {
    private var omitConflicts = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        omitConflicts = savedInstanceState?.getBoolean("omitConflicts") ?: false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("omitConflicts", omitConflicts)
        super.onSaveInstanceState(outState)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val data = requireArguments()
        val context = requireContext()
        val checkbox = MaterialCheckBox(context).apply {
            id = android.R.id.checkbox
            text = getString(R.string.history_import_omit_conflicts)
            isChecked = omitConflicts
            isEnabled = data.getInt("conflicts") > 0
            setOnCheckedChangeListener { _, checked ->
                omitConflicts = checked
                updateImportButton()
            }
        }
        val controls = LinearLayout(context).apply {
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
            addView(checkbox)
        }
        val counts = getString(
            R.string.history_import_preview_counts,
            data.getInt("new"),
            data.getInt("duplicates"),
            data.getInt("conflicts"),
            data.getInt("excluded"),
            data.getInt("unknown")
        )
        return MaterialAlertDialogBuilder(context)
            .setTitle(getString(R.string.history_import_preview_title, data.getString("profileName")))
            .setMessage("$counts\n\n${getString(R.string.history_import_preview_policy)}\n\n${getString(R.string.history_import_preview_unknown)}")
            .setView(controls)
            .setNegativeButton(R.string.cancel) { _, _ -> finish(confirmed = false) }
            .setPositiveButton(R.string.history_import_json) { _, _ -> finish(confirmed = true) }
            .create()
    }

    override fun onStart() {
        super.onStart()
        updateImportButton()
    }

    override fun onCancel(dialog: DialogInterface) {
        finish(confirmed = false)
        super.onCancel(dialog)
    }

    private fun updateImportButton() {
        (dialog as? AlertDialog)?.getButton(AlertDialog.BUTTON_POSITIVE)?.text = getString(
            R.string.history_import_apply,
            requireArguments().getInt(if (omitConflicts) "withoutConflicts" else "addable")
        )
    }

    private fun finish(confirmed: Boolean) {
        parentFragmentManager.setFragmentResult(
            RESULT,
            bundleOf(
                "preview" to requireArguments().getString("preview"),
                "profile" to requireArguments().getString("profile"),
                "confirmed" to confirmed,
                "omitConflicts" to omitConflicts
            )
        )
    }

    companion object {
        const val TAG = "history_import_preview"
        const val RESULT = "history_import_preview_result"

        internal fun create(data: Data) = HistoryImportPreviewDialog().apply {
            arguments = bundleOf(
                "preview" to data.getString("preview"),
                "profile" to data.getString("profile"),
                "profileName" to data.getString("profileName"),
                "new" to data.getInt("new", 0),
                "duplicates" to data.getInt("duplicates", 0),
                "conflicts" to data.getInt("conflicts", 0),
                "excluded" to data.getInt("excluded", 0),
                "unknown" to data.getInt("unknown", 0),
                "addable" to data.getInt("addable", 0),
                "withoutConflicts" to data.getInt("withoutConflicts", 0)
            )
        }
    }
}
