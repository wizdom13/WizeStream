/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.content.ActivityNotFoundException
import android.content.DialogInterface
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
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper

/** Dialogs own a captured profile; durable library writes never run on the main thread. */
internal class RadioLibraryManagement(
    private val fragment: Fragment,
    private val isSavedView: () -> Boolean,
    private val onChanged: () -> Unit
) {
    private var dialog: AlertDialog? = null
    private var dialogProfile: String? = null
    private val artworkPicker = RadioArtworkPickerState()
    private val imagePicker = fragment.registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = artworkPicker.consume()
        if (uri == null || target == null || !ownsProfile(target.profileId)) return@registerForActivityResult
        if (!org.schabi.newpipe.local.history.IncognitoSavingPolicy.allowUserSave(fragment.requireContext())) return@registerForActivityResult
        val context = fragment.requireContext().applicationContext
        change(target.profileId) { store ->
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Could not open artwork")
            input.use { store.replaceArtwork(target.stationUrl, it) }
        }
    }

    fun chooseArtwork(station: RadioStation, target: String) {
        if (!ownsProfile(target) || !station.canEditSavedMetadata) return
        if (!org.schabi.newpipe.local.history.IncognitoSavingPolicy.allowUserSave(fragment.requireContext())) return
        if (!artworkPicker.begin(RadioArtworkPickerState.Target(target, station.url))) return
        try {
            imagePicker.launch("image/*")
        } catch (_: ActivityNotFoundException) {
            artworkPicker.consume()
            Toast.makeText(fragment.requireContext(), R.string.radio_saved_change_failed, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            artworkPicker.consume()
            Toast.makeText(fragment.requireContext(), R.string.radio_saved_change_failed, Toast.LENGTH_LONG).show()
        }
    }

    fun removeArtwork(url: String, target: String) = change(target) { it.removeArtwork(url) }

    fun favorite(station: RadioStation, favorite: Boolean, target: String) = change(target) { it.setFavorite(station, favorite) }

    fun favoriteMany(stations: List<RadioStation>, favorite: Boolean, target: String) {
        if (!ownsProfile(target)) return
        if (!org.schabi.newpipe.local.history.IncognitoSavingPolicy.allowUserSave(fragment.requireContext())) return
        change(target) { it.setFavorites(stations, favorite) }
    }

    fun onViewCreated() {
        (fragment.requireActivity() as MenuHost).addMenuProvider(
            object : MenuProvider {
                override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                    val visible = fragment.requireActivity().supportFragmentManager.findFragmentById(R.id.fragment_holder)
                    if (visible !== fragment && fragment.parentFragment !== visible) return
                    menuInflater.inflate(R.menu.menu_radio_library, menu)
                }

                override fun onPrepareMenu(menu: Menu) {
                    menu.findItem(R.id.radio_saved_order)?.isVisible = isSavedView()
                }

                override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                    if (menuItem.itemId == R.id.radio_history) {
                        val manager = fragment.requireActivity().supportFragmentManager
                        if (!manager.isStateSaved) NavigationHelper.openRadioHistoryFragment(manager)
                        return true
                    }
                    if (menuItem.itemId != R.id.radio_saved_order || !isSavedView()) return false
                    showSortOrder()
                    return true
                }
            },
            fragment.viewLifecycleOwner,
            Lifecycle.State.RESUMED
        )
    }

    fun checkProfile() {
        if (dialogProfile?.let { !ownsProfile(it) } == true) onDestroyView()
        artworkPicker.retireUnless(::ownsProfile)
    }

    fun onDestroyView() {
        dialog?.dismiss()
        dialog = null
        dialogProfile = null
    }

    fun onCreate(state: Bundle?) {
        val saved = state?.getBundle(ARTWORK_PICKER_STATE) ?: return
        val profile = saved.getString("profile")
        val station = saved.getString("station")
        if (profile != null && station != null) {
            artworkPicker.restore(RadioArtworkPickerState.Target(profile, station), saved.getBoolean("retired"))
        }
    }

    fun onSaveInstanceState(state: Bundle) {
        val target = artworkPicker.pending ?: return
        state.putBundle(
            ARTWORK_PICKER_STATE,
            Bundle().apply {
                putString("profile", target.profileId)
                putString("station", target.stationUrl)
                putBoolean("retired", artworkPicker.retired)
            }
        )
    }

    fun showEdit(station: RadioStation, target: String) {
        if (!ownsProfile(target) || !station.canEditSavedMetadata) return
        onDestroyView()
        val content = fragment.layoutInflater.inflate(R.layout.dialog_radio_station_edit, null)
        val name = content.findViewById<TextInputLayout>(R.id.radio_edit_name_layout)
        val logo = content.findViewById<TextInputLayout>(R.id.radio_edit_logo_layout)
        name.editText?.setText(station.name)
        logo.editText?.setText(station.logoUrl.orEmpty())
        val editor = MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(R.string.radio_edit_station)
            .setView(content)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok, null)
            .show()
        dialog = editor
        dialogProfile = target
        editor.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            if (!ownsProfile(target)) {
                onDestroyView()
                return@setOnClickListener
            }
            val title = name.editText?.text.toString().trim()
            val logoText = logo.editText?.text.toString().trim()
            val logoUrl = secureRadioUrl(logoText)
            name.error = if (title.isEmpty()) fragment.getString(R.string.radio_station_name_required) else null
            logo.error = if (logoText.isNotEmpty() && logoUrl == null) fragment.getString(R.string.radio_station_logo_invalid) else null
            if (name.error != null || logo.error != null) return@setOnClickListener
            val metadataChange = RadioStationMetadataChange(
                name = title.takeIf { it != station.name },
                logo = if (logoUrl != station.logoUrl) RadioStationMetadataChange.Logo(logoUrl) else null
            )
            name.isEnabled = false
            logo.isEnabled = false
            editor.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled = false
            change(target, { saved ->
                if (dialog !== editor) return@change
                if (saved) {
                    onDestroyView()
                } else {
                    name.isEnabled = true
                    logo.isEnabled = true
                    editor.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled = true
                }
            }) { it.editMetadata(station.url, metadataChange) }
        }
    }

    fun move(url: String, direction: RadioStationMove, target: String) = change(target) { it.move(url, direction) }

    private fun showSortOrder() {
        val target = ProfileManager.getActiveProfileId(fragment.requireContext())
        if (!ownsProfile(target)) return
        onDestroyView()
        val order = RadioStationStore(fragment.requireContext(), target).sortOrder()
        val labels = intArrayOf(R.string.radio_saved_order_manual, R.string.radio_saved_order_name).map(fragment::getString).toTypedArray()
        dialogProfile = target
        dialog = MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(R.string.radio_saved_order)
            .setSingleChoiceItems(labels, order.ordinal) { selected, index ->
                selected.dismiss()
                change(target) { it.setSortOrder(RadioSavedSortOrder.entries[index]) }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun change(target: String, onFinished: (Boolean) -> Unit = {}, write: (RadioStationStore) -> Boolean) {
        if (!ownsProfile(target)) return
        val context = fragment.requireContext().applicationContext
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            val saved = try {
                withContext(Dispatchers.IO) { write(RadioStationStore(context, target)) }
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
            if (!ownsProfile(target)) return@launch
            onFinished(saved == true)
            if (saved == true) {
                onChanged()
            } else {
                Toast.makeText(context, if (saved == null) R.string.radio_saved_change_failed else R.string.radio_saved_change_unavailable, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun ownsProfile(target: String): Boolean = fragment.context?.let {
        fragment.view != null && ProfileManager.getActiveProfileId(it) == target && ProfileManager.getProfile(it, target) != null
    } == true

    companion object {
        private const val ARTWORK_PICKER_STATE = "radioArtworkPicker"
    }
}
