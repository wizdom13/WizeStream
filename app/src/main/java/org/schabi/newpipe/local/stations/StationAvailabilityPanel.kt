/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.stations

import android.content.Context
import android.content.DialogInterface
import android.text.format.DateFormat
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager

/** All results are transient and belong to the current view and profile. */
internal class StationAvailabilityPanel(private val fragment: Fragment, private val changed: () -> Unit) {
    private val results = linkedMapOf<String, StationCheckResult>()
    private var filter: StationStatus? = null
    private var owner: String? = null
    private var job: Job? = null
    private var dialog: AlertDialog? = null

    fun snapshot(): Map<String, StationCheckResult> = results.toMap()

    fun <T> filtered(rows: List<T>, key: (T) -> String): List<T> {
        val wanted = filter ?: return rows
        return rows.filter { (results[key(it)]?.status ?: StationStatus.UNKNOWN) == wanted }
    }

    fun isFiltered(): Boolean = filter != null

    fun cancel() {
        job?.cancel()
        dialog?.dismiss()
    }

    fun retire() {
        owner = null
        cancel()
        job = null
        dialog = null
        results.clear()
        filter = null
    }

    fun show(entries: List<StationCheckEntry>, profile: String) {
        if (owner != profile) {
            retire()
            owner = profile
        }
        if (!owns(profile) || job?.isActive == true) return
        val context = fragment.requireContext()
        dialog?.dismiss()
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.station_status_title)
            .setItems(arrayOf(context.getString(R.string.station_status_test), context.getString(R.string.station_status_filter))) { _, which ->
                if (owns(profile)) {
                    if (which == 0) select(entries, profile) else chooseFilter(profile)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun chooseFilter(profile: String) {
        val options = listOf(null, StationStatus.AVAILABLE, StationStatus.UNAVAILABLE, StationStatus.UNKNOWN)
        val context = fragment.requireContext()
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.station_status_filter)
            .setSingleChoiceItems(options.map { context.getString(it?.label() ?: R.string.station_status_all) }.toTypedArray(), options.indexOf(filter)) { picker, index ->
                if (owns(profile)) {
                    filter = options[index]
                    changed()
                }
                picker.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun select(entries: List<StationCheckEntry>, profile: String) {
        val context = fragment.requireContext()
        val rows = entries.distinctBy { it.key }
        if (rows.isEmpty()) {
            dialog = MaterialAlertDialogBuilder(context).setMessage(R.string.station_status_empty)
                .setPositiveButton(R.string.ok, null).show()
            return
        }
        val checked = BooleanArray(rows.size)
        val picker = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.station_status_pick, StationAvailabilityChecks.MAX_SELECTION))
            .setMultiChoiceItems(rows.map { it.name }.toTypedArray(), checked) { current, index, selected ->
                checked[index] = selected
                (current as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).isEnabled =
                    checked.count { it } in 1..StationAvailabilityChecks.MAX_SELECTION
            }
            .setPositiveButton(R.string.station_status_test) { _, _ ->
                val selected = rows.filterIndexed { index, _ -> checked[index] }
                if (owns(profile) && selected.size in 1..StationAvailabilityChecks.MAX_SELECTION) start(selected, profile)
            }
            .setNeutralButton(R.string.subscription_select_all, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        picker.setOnShowListener {
            picker.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled = false
            picker.getButton(DialogInterface.BUTTON_NEUTRAL).apply {
                isEnabled = rows.size <= StationAvailabilityChecks.MAX_SELECTION
                setOnClickListener {
                    checked.fill(true)
                    checked.indices.forEach { picker.listView.setItemChecked(it, true) }
                    picker.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled = true
                }
            }
        }
        dialog = picker
        picker.show()
    }

    private fun start(entries: List<StationCheckEntry>, profile: String) {
        val context = fragment.requireContext()
        var finished = 0
        val progress = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.station_status_test)
            .setMessage(context.getString(R.string.station_status_progress, 0, entries.size))
            .setNegativeButton(R.string.cancel) { _, _ -> job?.cancel() }
            .create()
        progress.setOnCancelListener { job?.cancel() }
        dialog = progress
        progress.show()
        job = fragment.viewLifecycleOwner.lifecycleScope.launch {
            try {
                StationAvailabilityChecks.run(entries) { entry, result ->
                    if (!owns(profile)) throw CancellationException("Station list retired")
                    results.remove(entry.key)
                    results[entry.key] = result
                    while (results.size > 2000) results.remove(results.keys.first())
                    finished++
                    progress.setMessage(context.getString(R.string.station_status_progress, finished, entries.size))
                }
            } finally {
                progress.dismiss()
                if (owns(profile)) changed()
            }
        }
    }

    private fun owns(profile: String): Boolean = owner == profile && fragment.view != null &&
        fragment.context?.let { ProfileManager.getActiveProfileId(it) == profile } == true
}

internal fun StationStatus.label(): Int = when (this) {
    StationStatus.AVAILABLE -> R.string.station_status_available
    StationStatus.UNAVAILABLE -> R.string.station_status_unavailable
    StationStatus.UNKNOWN -> R.string.station_status_unknown
}

internal fun StationCheckResult.label(context: Context): String = context.getString(
    R.string.station_status_checked,
    context.getString(status.label()),
    DateFormat.getTimeFormat(context).format(Date(checkedAt))
)
