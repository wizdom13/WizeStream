/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager

/** Registers stable SAF launchers before creation and observes operations only while the radio view exists. */
internal class RadioPlaylistTransfer(private val fragment: Fragment, private val onImported: () -> Unit) {
    private val model: RadioPlaylistTransferModel by lazy { ViewModelProvider(fragment)[RadioPlaylistTransferModel::class.java] }
    private var dialog: AlertDialog? = null
    private val importFile = fragment.registerForActivityResult(
        object : ActivityResultContracts.OpenDocument() {
            override fun createIntent(context: Context, input: Array<String>): Intent = super.createIntent(context, input)
                .addCategory(Intent.CATEGORY_OPENABLE)
        }
    ) { model.receiveImport(it) }
    private val exportFiles = RadioPlaylistFormat.entries.associateWith { format ->
        fragment.registerForActivityResult(ActivityResultContracts.CreateDocument(format.mimeType)) { model.receiveExport(format, it) }
    }

    fun onCreate(state: Bundle?) = model.restore(state?.getBundle(STATE_KEY))

    fun onSaveInstanceState(state: Bundle) = state.putBundle(STATE_KEY, model.save())

    fun onViewCreated() {
        (fragment.requireActivity() as MenuHost).addMenuProvider(
            object : MenuProvider {
                override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                    val visible = fragment.requireActivity().supportFragmentManager.findFragmentById(R.id.fragment_holder)
                    if (visible !== fragment && fragment.parentFragment !== visible) return
                    menuInflater.inflate(R.menu.menu_radio, menu)
                }

                override fun onPrepareMenu(menu: Menu) {
                    val enabled = model.state.value == RadioPlaylistTransferState.Idle
                    menu.findItem(R.id.radio_import_playlists)?.isEnabled = enabled
                    menu.findItem(R.id.radio_export_playlists)?.isEnabled = enabled
                }

                override fun onMenuItemSelected(menuItem: MenuItem): Boolean = when (menuItem.itemId) {
                    R.id.radio_import_playlists -> {
                        if (model.beginImport()) {
                            try {
                                // Providers use several MIME types for these text formats; validate the contents after selection.
                                importFile.launch(arrayOf("*/*"))
                            } catch (_: ActivityNotFoundException) {
                                model.pickerFailed()
                            } catch (_: SecurityException) {
                                model.pickerFailed()
                            }
                        }
                        true
                    }

                    R.id.radio_export_playlists -> {
                        showExportFormats()
                        true
                    }

                    else -> false
                }
            },
            fragment.viewLifecycleOwner,
            Lifecycle.State.RESUMED
        )
        model.state.observe(fragment.viewLifecycleOwner, ::render)
    }

    fun onResume() = model.checkProfile()

    fun onDestroyView() {
        dialog?.dismiss()
        dialog = null
    }

    private fun showExportFormats() {
        val context = fragment.requireContext()
        val target = ProfileManager.getActiveProfileId(context)
        dialog?.dismiss()
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.radio_playlist_export)
            .setItems(arrayOf("M3U (.m3u)", "PLS (.pls)")) { _, index ->
                model.beginExport(RadioPlaylistFormat.entries[index], target)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun render(state: RadioPlaylistTransferState) {
        val context = fragment.context ?: return
        dialog?.dismiss()
        dialog = null
        (fragment.requireActivity() as MenuHost).invalidateMenu()
        when (state) {
            RadioPlaylistTransferState.Idle -> Unit

            is RadioPlaylistTransferState.Working -> {
                dialog = MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.live_radio)
                    .setMessage(R.string.radio_playlist_working)
                    .setCancelable(false)
                    .apply { if (state.cancellable) setNegativeButton(R.string.cancel) { _, _ -> model.cancel() } }
                    .show()
            }

            is RadioPlaylistTransferState.Preview -> {
                val profile = ProfileManager.getProfile(context, state.profileId)
                if (ProfileManager.getActiveProfileId(context) != state.profileId || profile == null) {
                    model.checkProfile()
                    return
                }
                val imported = state.imported
                val message = buildString {
                    append(context.getString(R.string.radio_playlist_preview, ProfileManager.getDisplayName(context, profile)))
                    append("\n\n")
                    append(context.getString(R.string.radio_playlist_counts, imported.stations.size - state.existing, state.existing, imported.skipped))
                    append("\n\n")
                    append(imported.stations.take(10).joinToString("\n") { it.name })
                    if (imported.stations.size > 10) append("\n").append(context.getString(R.string.radio_playlist_more, imported.stations.size - 10))
                }
                dialog = MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.radio_playlist_import)
                    .setMessage(message)
                    .setNegativeButton(R.string.cancel) { _, _ -> model.cancel() }
                    .setOnCancelListener { model.cancel() }
                    .setPositiveButton(R.string.radio_playlist_import) { _, _ -> model.confirmImport() }
                    .show()
            }

            is RadioPlaylistTransferState.PickExport -> {
                model.exportPickerLaunched()
                try {
                    exportFiles.getValue(state.request.format).launch("WizeStream-radio.${state.request.format.extension}")
                } catch (_: ActivityNotFoundException) {
                    model.pickerFailed()
                } catch (_: SecurityException) {
                    model.pickerFailed()
                }
            }

            is RadioPlaylistTransferState.Message -> {
                model.acknowledgeMessage()
                if (state.importedProfile != null && ProfileManager.getActiveProfileId(context) == state.importedProfile) onImported()
                Toast.makeText(context, context.getString(state.resource, *state.counts.toTypedArray()), Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        private const val STATE_KEY = "radioPlaylistTransfer"
    }
}
