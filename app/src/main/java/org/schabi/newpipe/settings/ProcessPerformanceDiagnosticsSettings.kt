/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.settings

import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.preference.Preference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.player.diagnostics.ProcessPerformanceDiagnostics
import org.schabi.newpipe.util.external_communication.ShareUtils

object ProcessPerformanceDiagnosticsSettings {
    @JvmStatic
    fun bind(fragment: DebugSettingsFragment) {
        val start = fragment.requirePreference<Preference>(R.string.process_performance_start_key)
        val stop = fragment.requirePreference<Preference>(R.string.process_performance_stop_key)
        val report = fragment.requirePreference<Preference>(R.string.process_performance_report_key)
        if (!ProcessPerformanceDiagnostics.isAvailable()) {
            listOf(start, stop, report).forEach { fragment.preferenceScreen.removePreference(it) }
            return
        }
        start.setOnPreferenceClickListener {
            val options = arrayOf(fragment.getString(R.string.process_performance_30), fragment.getString(R.string.process_performance_60))
            val dialog = MaterialAlertDialogBuilder(fragment.requireContext())
                .setTitle(R.string.process_performance_start)
                .setItems(options) { _, index ->
                    val started = ProcessPerformanceDiagnostics.start(fragment.requireContext(), if (index == 0) 30 else 60)
                    val message = if (started) R.string.process_performance_started else R.string.process_performance_running
                    Toast.makeText(fragment.requireContext(), message, Toast.LENGTH_LONG).show()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .create()
            show(fragment, dialog)
            true
        }
        stop.setOnPreferenceClickListener {
            val stopped = ProcessPerformanceDiagnostics.stop()
            Toast.makeText(
                fragment.requireContext(),
                if (stopped) R.string.process_performance_stopped else R.string.process_performance_inactive,
                Toast.LENGTH_SHORT
            ).show()
            true
        }
        report.setOnPreferenceClickListener {
            val text = ProcessPerformanceDiagnostics.report()
            if (text == null) {
                Toast.makeText(fragment.requireContext(), R.string.process_performance_inactive, Toast.LENGTH_SHORT).show()
            } else {
                val dialog = MaterialAlertDialogBuilder(fragment.requireContext())
                    .setTitle(R.string.process_performance_report)
                    .setMessage(text)
                    .setPositiveButton(android.R.string.copy) { _, _ -> ShareUtils.copyToClipboard(fragment.requireContext(), text) }
                    .setNegativeButton(R.string.rendering_diagnostics_clear) { _, _ -> ProcessPerformanceDiagnostics.clear() }
                    .setNeutralButton(android.R.string.cancel, null)
                    .create()
                show(fragment, dialog)
            }
            true
        }
    }

    private fun show(fragment: DebugSettingsFragment, dialog: AlertDialog) {
        val owner = fragment.viewLifecycleOwner
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) = dialog.dismiss()
        }
        owner.lifecycle.addObserver(observer)
        dialog.setOnDismissListener { owner.lifecycle.removeObserver(observer) }
        dialog.show()
    }
}
