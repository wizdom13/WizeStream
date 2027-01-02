/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager
import us.shandian.giga.get.FinishedMission

class DownloadExport(private val fragment: Fragment) {
    private var pending: Bundle? = null
    private val picker = fragment.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val request = pending ?: return@registerForActivityResult
        pending = null
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val target = result.data?.data ?: return@registerForActivityResult
        val app = fragment.requireContext().applicationContext
        fragment.lifecycleScope.launch {
            val success = withContext(Dispatchers.IO) {
                var writing = false
                runCatching {
                    require(target.scheme == "content")
                    require(request.getString("profile") == ProfileManager.getActiveProfileId(app))
                    val source = Uri.parse(request.getString("source"))
                    require(PrivateDownloads.owns(app, source))
                    val file = File(requireNotNull(source.path))
                    val bytes = request.getLong("bytes")
                    require(file.length() == bytes && file.lastModified() == request.getLong("modified"))
                    file.inputStream().use { input ->
                        requireNotNull(app.contentResolver.openOutputStream(target, "wt")).use { output ->
                            writing = true
                            check(input.copyTo(output) == bytes)
                        }
                    }
                }.onFailure {
                    if (writing) {
                        runCatching {
                            if (android.provider.DocumentsContract.isDocumentUri(app, target)) {
                                android.provider.DocumentsContract.deleteDocument(app.contentResolver, target)
                            }
                        }
                    }
                }.isSuccess
            }
            Toast.makeText(app, if (success) R.string.private_download_export_done else R.string.private_download_export_failed, Toast.LENGTH_LONG).show()
        }
    }

    fun start(mission: FinishedMission) {
        val context = fragment.requireContext()
        val source = mission.storage.uri
        if (!PrivateDownloads.owns(context, source) || pending != null) return
        val file = File(requireNotNull(source.path))
        pending = Bundle().apply {
            putString("source", source.toString())
            putString("profile", ProfileManager.getActiveProfileId(context))
            putLong("bytes", file.length())
            putLong("modified", file.lastModified())
        }
        runCatching {
            picker.launch(
                Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = mission.mimeType?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
                    putExtra(Intent.EXTRA_TITLE, file.name)
                }
            )
        }.onFailure {
            pending = null
            Toast.makeText(context, R.string.private_download_export_failed, Toast.LENGTH_LONG).show()
        }
    }

    fun save(state: Bundle) = state.putBundle("pending-export", pending)
    fun restore(state: Bundle?) {
        pending = state?.getBundle("pending-export")
    }
}
