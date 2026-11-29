/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.util

import com.nononsenseapps.filepicker.AbstractFilePickerFragment
import java.io.File

/** Exercises the legacy picker UI on modern Android using only an app-owned test directory. */
class FilePickerTestActivity : FilePickerActivityHelper() {
    override fun getFragment(
        startPath: String?,
        mode: Int,
        allowMultiple: Boolean,
        allowCreateDir: Boolean,
        allowExistingFile: Boolean,
        singleClick: Boolean
    ): AbstractFilePickerFragment<File> = AppDirectoryFragment().apply {
        setArgs(requireNotNull(startPath), mode, allowMultiple, allowCreateDir, allowExistingFile, singleClick)
    }

    class AppDirectoryFragment : FilePickerActivityHelper.CustomFilePickerFragment() {
        override fun hasPermission(path: File): Boolean {
            val appDirectory = requireNotNull(requireContext().getExternalFilesDir(null)).canonicalFile
            val testDirectory = File(requireNotNull(requireArguments().getString(KEY_START_PATH))).canonicalFile
            val requestedDirectory = path.canonicalFile
            // NNF's obsolete WRITE_EXTERNAL_STORAGE check would cancel the host on API 29+.
            // Only replace that gate for accessible directories inside this test's private root.
            return isWithin(testDirectory, appDirectory) &&
                isWithin(requestedDirectory, testDirectory) &&
                requestedDirectory.isDirectory && requestedDirectory.canRead() && requestedDirectory.canWrite()
        }

        private fun isWithin(directory: File, root: File) = directory == root || directory.path.startsWith(root.path + File.separator)
    }
}
