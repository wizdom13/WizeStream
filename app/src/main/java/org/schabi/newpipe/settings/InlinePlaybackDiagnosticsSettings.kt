/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.settings

import android.widget.Toast
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.preference.Preference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.player.diagnostics.InlinePlaybackDiagnostics
import org.schabi.newpipe.util.external_communication.ShareUtils

object InlinePlaybackDiagnosticsSettings {
    @JvmStatic
    fun bind(fragment: DebugSettingsFragment) {
        val capture = requireNotNull(fragment.findPreference<Preference>(fragment.getString(R.string.inline_diagnostics_capture_key)))
        val report = requireNotNull(fragment.findPreference<Preference>(fragment.getString(R.string.inline_diagnostics_report_key)))
        val extended = requireNotNull(fragment.findPreference<Preference>("playback_stall_trace"))
        if (!InlinePlaybackDiagnostics.isAvailable()) {
            fragment.preferenceScreen.removePreference(extended)
            fragment.preferenceScreen.removePreference(capture)
            fragment.preferenceScreen.removePreference(report)
            return
        }
        report.isEnabled = InlinePlaybackDiagnostics.report() != null
        extended.setOnPreferenceClickListener {
            if (InlinePlaybackDiagnostics.startCapture(fragment.requireContext(), extended = true)) {
                report.isEnabled = true
                Toast.makeText(fragment.requireContext(), R.string.stall_trace_started, Toast.LENGTH_LONG).show()
            }
            true
        }
        capture.setOnPreferenceClickListener {
            if (InlinePlaybackDiagnostics.startCapture(fragment.requireContext())) {
                report.isEnabled = true
                Toast.makeText(fragment.requireContext(), R.string.inline_diagnostics_started, Toast.LENGTH_LONG).show()
            }
            true
        }
        report.setOnPreferenceClickListener {
            InlinePlaybackDiagnostics.report()?.let { text ->
                val dialog = MaterialAlertDialogBuilder(fragment.requireContext())
                    .setTitle(R.string.inline_diagnostics_report_title)
                    .setMessage(text)
                    .setPositiveButton(android.R.string.copy) { _, _ -> ShareUtils.copyToClipboard(fragment.requireContext(), text) }
                    .setNegativeButton(R.string.rendering_diagnostics_clear) { _, _ ->
                        InlinePlaybackDiagnostics.clear()
                        report.isEnabled = false
                    }
                    .setNeutralButton(android.R.string.cancel, null)
                    .create()
                val owner = fragment.viewLifecycleOwner
                val observer = object : DefaultLifecycleObserver {
                    override fun onDestroy(owner: LifecycleOwner) = dialog.dismiss()
                }
                owner.lifecycle.addObserver(observer)
                dialog.setOnDismissListener { owner.lifecycle.removeObserver(observer) }
                dialog.show()
            }
            true
        }
    }
}
