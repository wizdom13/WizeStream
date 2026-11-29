/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.util

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import com.nononsenseapps.filepicker.NewFolderFragment
import com.nononsenseapps.filepicker.NewItemFragment
import com.nononsenseapps.filepicker.R as FilePickerR
import org.schabi.newpipe.databinding.DialogFilePickerFolderBinding

/** Keeps the file picker's filename rules and creation callback inside a Material dialog. */
class MaterialNewFolderDialog : NewFolderFragment() {
    private var folderName = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        folderName = savedInstanceState?.getString(NAME).orEmpty()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        // The legacy picker keeps its NNF/AppCompat activity theme and Android 8 toolbar.
        // Its alert needs a complete Material theme before the builder applies its overlay.
        val builder = FilePickerDialogTheme.createBuilder(requireContext())
        val binding = DialogFilePickerFolderBinding.inflate(LayoutInflater.from(builder.context))
        binding.filePickerFolderName.apply {
            setText(folderName)
            setSelection(text?.length ?: 0)
            doAfterTextChanged {
                folderName = it?.toString().orEmpty()
                (dialog as? AlertDialog)?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = validateName(folderName)
            }
        }
        return builder.setTitle(FilePickerR.string.nnf_new_folder)
            .setView(binding.root)
            .setPositiveButton(FilePickerR.string.nnf_new_folder_ok, null)
            .setNegativeButton(FilePickerR.string.nnf_new_folder_cancel, null)
            .create()
    }

    override fun onStart() {
        super.onStart()
        val alert = requireDialog() as AlertDialog
        alert.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener { alert.cancel() }
        alert.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            isEnabled = validateName(folderName)
            setOnClickListener {
                if (validateName(folderName)) {
                    // Resolve the restored parent rather than retaining the old picker instance.
                    (parentFragment as? NewItemFragment.OnNewFolderListener)?.onNewFolder(folderName)
                    dismiss()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(NAME, folderName)
        super.onSaveInstanceState(outState)
    }

    companion object {
        private const val TAG = "material_new_folder"
        private const val NAME = "folder_name"

        @JvmStatic
        fun show(picker: FilePickerActivityHelper.CustomFilePickerFragment) {
            if (!picker.isAdded || picker.isRemoving) return
            val manager = picker.childFragmentManager
            if (!manager.isStateSaved && manager.findFragmentByTag(TAG) == null) {
                MaterialNewFolderDialog().show(manager, TAG)
            }
        }
    }
}
