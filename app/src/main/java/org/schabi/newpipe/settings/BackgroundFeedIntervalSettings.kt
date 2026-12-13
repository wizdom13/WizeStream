/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.preference.ListPreference
import androidx.preference.Preference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.local.feed.service.BackgroundFeedRefreshWorker

object BackgroundFeedIntervalSettings {
    private const val CUSTOM = "custom"

    @JvmStatic
    fun bind(preference: ListPreference) {
        val context = preference.context
        preference.entries = context.resources.getTextArray(R.array.background_feed_interval_entries) +
            context.getText(R.string.background_feed_interval_custom)
        preference.entryValues = context.resources.getTextArray(R.array.background_feed_interval_values) + CUSTOM
        preference.summaryProvider = Preference.SummaryProvider<ListPreference> { pref ->
            pref.entry?.takeUnless { pref.value == CUSTOM }
                ?: context.getString(R.string.background_feed_interval_minutes, BackgroundFeedRefreshWorker.intervalMinutes(pref.value))
        }
        preference.setOnPreferenceChangeListener { _, value ->
            if (value != CUSTOM) {
                BackgroundFeedRefreshWorker.validatedInterval(value as? String) != null
            } else {
                showCustom(preference)
                false
            }
        }
    }

    private fun showCustom(preference: ListPreference) {
        val context = preference.context
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(BackgroundFeedRefreshWorker.intervalMinutes(preference.value).toString())
            selectAll()
        }
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
            addView(input)
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.background_feed_interval_custom)
            .setMessage(R.string.background_feed_interval_range)
            .setView(layout)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val minutes = BackgroundFeedRefreshWorker.validatedInterval(input.text.toString())
                if (minutes == null) {
                    input.error = context.getString(R.string.background_feed_interval_range)
                } else {
                    preference.value = minutes.toString()
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }
}
