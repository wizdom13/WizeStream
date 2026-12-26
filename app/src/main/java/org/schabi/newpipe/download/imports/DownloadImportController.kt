/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download.imports

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.function.Supplier
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.streams.io.NoFileManagerSafeGuard
import us.shandian.giga.service.DownloadManager

class DownloadImportController(
    private val fragment: Fragment,
    private val manager: Supplier<DownloadManager?>,
    private val refresh: Runnable
) {
    private var owner: String? = null
    private var task: Disposable? = null
    private var dialog: AlertDialog? = null
    private val picker = fragment.registerForActivityResult(StartActivityForResult()) { result ->
        val profile = owner
        owner = null
        val tree = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && profile != null && tree != null && current(profile)) {
            scan(profile, tree)
        }
    }

    fun restore(state: Bundle?) {
        owner = state?.getString(OWNER)
    }

    fun save(state: Bundle) = state.putString(OWNER, owner)

    fun start() {
        val context = fragment.requireContext()
        if (task?.isDisposed == false) return
        owner = ProfileManager.getActiveProfileId(context)
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
        NoFileManagerSafeGuard.launchSafe(picker, intent, "DownloadImport", context)
    }

    private fun current(profile: String) = fragment.view != null && !fragment.parentFragmentManager.isStateSaved &&
        ProfileManager.getActiveProfileId(fragment.requireContext()) == profile

    private fun scan(profile: String, tree: Uri) {
        val context = fragment.requireContext().applicationContext
        val downloads = manager.get() ?: return failure()
        val signal = CancellationSignal()
        dialog = MaterialAlertDialogBuilder(fragment.requireContext())
            .setMessage(R.string.download_import_scanning)
            .setNegativeButton(R.string.cancel) { _, _ -> cancel() }
            .setOnCancelListener { cancel() }
            .show()
        task = Single.fromCallable {
            val resolver = context.contentResolver
            val grants = resolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }.toSet()
            val known = ImportedDownloads.managed(downloads.importSnapshot()).toMutableSet()
            // Lost grants are eligible for reconnection on the next confirmed import.
            ImportedDownloads.read(context, profile).forEach { existing ->
                val root = android.provider.DocumentsContract.buildTreeDocumentUri(
                    existing.uri.authority,
                    android.provider.DocumentsContract.getTreeDocumentId(existing.uri)
                )
                if (root in grants) known.add(existing.key)
            }
            DownloadFolderScan.scan(resolver, tree, known, signal)
        }
            .doOnDispose { signal.cancel() }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ result ->
                dialog?.dismiss()
                if (current(profile)) preview(profile, tree, result)
            }, { failure() })
    }

    private fun preview(profile: String, tree: Uri, result: ImportPreview) {
        val files = result.files
        val summary = fragment.getString(R.string.download_import_summary, files.size, result.duplicates, result.skipped)
        val builder = MaterialAlertDialogBuilder(fragment.requireContext()).setTitle(summary)
        if (files.isEmpty()) {
            dialog = builder.setMessage(R.string.download_import_empty).setPositiveButton(R.string.ok, null).show()
            return
        }
        val selected = BooleanArray(files.size) { true }
        dialog = builder.setMultiChoiceItems(files.map { it.name }.toTypedArray(), selected) { _, i, checked ->
            selected[i] = checked
        }.setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.download_import_add) { _, _ ->
                val chosen = files.filterIndexed { index, _ -> selected[index] }
                if (chosen.isNotEmpty() && current(profile)) saveSelection(profile, tree, chosen)
            }.show()
    }

    private fun saveSelection(profile: String, tree: Uri, chosen: List<ImportedFile>) {
        val context = fragment.requireContext().applicationContext
        val downloads = manager.get() ?: return failure()
        task = Single.fromCallable {
            check(ProfileManager.getActiveProfileId(context) == profile)
            context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ImportedDownloads.add(context, profile, chosen, ImportedDownloads.managed(downloads.importSnapshot()))
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ count ->
                if (current(profile)) {
                    refresh.run()
                    Toast.makeText(context, context.getString(R.string.download_import_done, count), Toast.LENGTH_SHORT).show()
                }
            }, { failure() })
    }

    private fun failure() {
        dialog?.dismiss()
        fragment.context?.let { Toast.makeText(it, R.string.download_import_error, Toast.LENGTH_LONG).show() }
    }

    fun cancel() {
        task?.dispose()
        task = null
        dialog?.dismiss()
        dialog = null
    }

    private companion object {
        const val OWNER = "downloads_import_owner"
    }
}
