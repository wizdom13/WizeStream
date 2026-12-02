/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.app.Application
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.R
import org.schabi.newpipe.local.tv.TvPlaylistLimitException
import org.schabi.newpipe.profiles.ProfileManager

internal data class RadioPlaylistExportRequest(val profileId: String, val format: RadioPlaylistFormat)

internal sealed interface RadioPlaylistTransferState {
    data object Idle : RadioPlaylistTransferState
    data class Working(val cancellable: Boolean) : RadioPlaylistTransferState
    data class PickExport(val request: RadioPlaylistExportRequest) : RadioPlaylistTransferState
    data class Preview(val profileId: String, val imported: RadioPlaylistImport, val existing: Int) : RadioPlaylistTransferState
    data class Message(val resource: Int, val counts: List<Int> = emptyList(), val importedProfile: String? = null) : RadioPlaylistTransferState
}

/** Keeps parsing and accepted file operations alive across view recreation without putting station lists in Bundles. */
internal class RadioPlaylistTransferModel @JvmOverloads constructor(
    application: Application,
    private val io: CoroutineDispatcher = Dispatchers.IO
) : AndroidViewModel(application) {
    private val app: Application get() = getApplication()
    private val mutableState = MutableLiveData<RadioPlaylistTransferState>(RadioPlaylistTransferState.Idle)
    val state: LiveData<RadioPlaylistTransferState> = mutableState
    private var restored = false
    private var work: Job? = null
    private var importProfile: String? = null
    private var importUri: Uri? = null
    private var exportRequest: RadioPlaylistExportRequest? = null
    private var exportUri: Uri? = null

    fun restore(saved: Bundle?) {
        if (restored) return
        restored = true
        importProfile = saved?.getString("importProfile")
        importUri = saved?.getString("importUri")?.let(Uri::parse)
        val exportProfile = saved?.getString("exportProfile")
        val format = RadioPlaylistFormat.entries.firstOrNull { it.name == saved?.getString("exportFormat") }
        exportRequest = if (exportProfile != null && format != null) RadioPlaylistExportRequest(exportProfile, format) else null
        exportUri = saved?.getString("exportUri")?.let(Uri::parse)
        when {
            importProfile != null && importUri != null -> receiveImport(importUri)
            exportRequest != null && exportUri != null -> receiveExport(requireNotNull(exportRequest).format, exportUri)
        }
    }

    fun save(): Bundle = Bundle().apply {
        putString("importProfile", importProfile)
        putString("importUri", importUri?.toString())
        putString("exportProfile", exportRequest?.profileId)
        putString("exportFormat", exportRequest?.format?.name)
        putString("exportUri", exportUri?.toString())
    }

    fun beginImport(): Boolean {
        if (mutableState.value != RadioPlaylistTransferState.Idle) return false
        importProfile = ProfileManager.getActiveProfileId(app)
        importUri = null
        return true
    }

    fun receiveImport(uri: Uri?) {
        val target = importProfile ?: return
        if (uri == null) {
            clearPending()
            return
        }
        importUri = uri
        runWork(target, true) {
            val preview = withContext(io) {
                requireOwner(target)
                val imported = app.contentResolver.openInputStream(uri)?.use(RadioPlaylistFiles::read)
                    ?: throw IOException("Cannot read station playlist")
                val savedUrls = RadioStationStore(app, target).read().mapTo(hashSetOf()) { it.url }
                RadioPlaylistTransferState.Preview(target, imported, imported.stations.count { it.url in savedUrls })
            }
            requireOwner(target)
            mutableState.value = preview
        }
    }

    fun confirmImport() {
        val preview = mutableState.value as? RadioPlaylistTransferState.Preview ?: return
        runWork(preview.profileId, false) {
            val result = withContext(io) {
                RadioStationStore(app, preview.profileId).appendImported(preview.imported.stations)
                    ?: throw ProfileChangedException()
            }
            clearPending()
            mutableState.value = RadioPlaylistTransferState.Message(
                R.string.radio_playlist_imported,
                listOf(result.added, result.existing, preview.imported.skipped),
                preview.profileId
            )
        }
    }

    fun beginExport(format: RadioPlaylistFormat, target: String = ProfileManager.getActiveProfileId(app)) {
        if (mutableState.value != RadioPlaylistTransferState.Idle) return
        runWork(target, true) {
            val hasStations = withContext(io) { RadioStationStore(app, target).read().isNotEmpty() }
            requireOwner(target)
            if (!hasStations) {
                mutableState.value = RadioPlaylistTransferState.Message(R.string.radio_playlist_export_empty)
            } else {
                val request = RadioPlaylistExportRequest(target, format)
                exportRequest = request
                mutableState.value = RadioPlaylistTransferState.PickExport(request)
            }
        }
    }

    fun exportPickerLaunched() {
        if (mutableState.value is RadioPlaylistTransferState.PickExport) mutableState.value = RadioPlaylistTransferState.Idle
    }

    fun receiveExport(format: RadioPlaylistFormat, uri: Uri?) {
        val request = exportRequest?.takeIf { it.format == format } ?: return
        if (uri == null) {
            clearPending()
            return
        }
        exportUri = uri
        runWork(request.profileId, false) {
            val count = withContext(io) {
                requireOwner(request.profileId)
                val saved = RadioStationStore(app, request.profileId).read()
                val bytes = RadioPlaylistFiles.encode(saved, request.format)
                requireOwner(request.profileId)
                app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
                    ?: throw IOException("Cannot write station playlist")
                saved.size
            }
            clearPending()
            mutableState.value = RadioPlaylistTransferState.Message(R.string.radio_playlist_exported, listOf(count))
        }
    }

    fun cancel() {
        if ((mutableState.value as? RadioPlaylistTransferState.Working)?.cancellable == false) return
        work?.cancel()
        clearPending()
        mutableState.value = RadioPlaylistTransferState.Idle
    }

    fun pickerFailed() {
        clearPending()
        mutableState.value = RadioPlaylistTransferState.Message(R.string.radio_playlist_file_error)
    }

    fun checkProfile() {
        val target = importProfile ?: exportRequest?.profileId ?: return
        if (ProfileManager.getActiveProfileId(app) != target || ProfileManager.getProfile(app, target) == null) {
            work?.cancel()
            fail(R.string.radio_playlist_profile_changed)
        }
    }

    fun acknowledgeMessage() {
        if (mutableState.value is RadioPlaylistTransferState.Message) mutableState.value = RadioPlaylistTransferState.Idle
    }

    private fun runWork(target: String, cancellable: Boolean, action: suspend () -> Unit) {
        work?.cancel()
        mutableState.value = RadioPlaylistTransferState.Working(cancellable)
        work = viewModelScope.launch {
            try {
                requireOwner(target)
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (_: ProfileChangedException) {
                fail(R.string.radio_playlist_profile_changed)
            } catch (_: TvPlaylistLimitException) {
                fail(R.string.radio_playlist_limit_error)
            } catch (_: IOException) {
                fail(R.string.radio_playlist_file_error)
            } catch (_: SecurityException) {
                fail(R.string.radio_playlist_file_error)
            } catch (_: IllegalArgumentException) {
                fail(R.string.radio_playlist_file_error)
            }
        }
    }

    private fun fail(message: Int) {
        clearPending()
        mutableState.value = RadioPlaylistTransferState.Message(message)
    }

    private fun clearPending() {
        importProfile = null
        importUri = null
        exportRequest = null
        exportUri = null
    }

    private fun requireOwner(target: String) {
        if (ProfileManager.getActiveProfileId(app) != target || ProfileManager.getProfile(app, target) == null) throw ProfileChangedException()
    }

    private class ProfileChangedException : IOException()
}
