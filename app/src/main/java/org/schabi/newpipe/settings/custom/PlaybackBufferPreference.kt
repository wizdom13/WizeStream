/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.custom

import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.util.AttributeSet
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.player.helper.PlaybackBufferSettings
import org.schabi.newpipe.player.helper.PlaybackBufferSettings.Configuration

class PlaybackBufferPreference(context: Context, attrs: AttributeSet?) : Preference(context, attrs) {
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val modes = listOf(PlaybackBufferSettings.ORIGINAL, PlaybackBufferSettings.DATA_SAVER, PlaybackBufferSettings.RESILIENT, PlaybackBufferSettings.CUSTOM)

    override fun getSummary(): CharSequence = context.getString(
        R.string.playback_buffer_summary,
        context.resources.getStringArray(R.array.playback_buffer_preset_names)[modes.indexOf(PlaybackBufferSettings.selected(preferences))]
    )

    override fun onClick() {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.playback_buffer_title)
            .setSingleChoiceItems(
                R.array.playback_buffer_preset_names,
                modes.indexOf(PlaybackBufferSettings.selected(preferences))
            ) { dialog, index ->
                dialog.dismiss()
                if (modes[index] == PlaybackBufferSettings.CUSTOM) {
                    showCustom()
                } else {
                    preferences.edit().putString(PlaybackBufferSettings.MODE, modes[index]).apply()
                    notifyChanged()
                }
            }
            .setNeutralButton(R.string.playback_buffer_details) { _, _ ->
                MaterialAlertDialogBuilder(context).setTitle(R.string.playback_buffer_title)
                    .setMessage(R.string.playback_buffer_explanation).setPositiveButton(android.R.string.ok, null).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showCustom() {
        val initial = PlaybackBufferSettings.configuration(preferences) ?: PlaybackBufferSettings.customDefaults
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding / 2, padding, padding / 2)
        }
        layout.addView(TextView(context).apply { setText(R.string.playback_buffer_custom_help) })
        fun field(label: Int, value: String, decimal: Boolean = true): EditText {
            layout.addView(TextView(context).apply { setText(label) })
            return EditText(context).apply {
                contentDescription = context.getString(label)
                inputType = InputType.TYPE_CLASS_NUMBER or if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0
                filters = arrayOf(InputFilter.LengthFilter(9))
                setSingleLine()
                setText(value)
                layout.addView(this)
            }
        }
        val min = field(R.string.playback_buffer_min, seconds(initial.minMs))
        val max = field(R.string.playback_buffer_max, seconds(initial.maxMs))
        val start = field(R.string.playback_buffer_start, seconds(initial.startMs))
        val rebuffer = field(R.string.playback_buffer_rebuffer, seconds(initial.rebufferMs))
        val memory = field(R.string.playback_buffer_memory, initial.memoryMiB.toString(), false)
        val ahead = field(R.string.playback_buffer_ahead, initial.prepareAhead.toString(), false)
        val unmetered = SwitchCompat(context).apply {
            setText(R.string.playback_buffer_unmetered)
            isChecked = initial.unmeteredOnly
            layout.addView(this)
        }
        val error = TextView(context).apply {
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
            layout.addView(this)
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.playback_buffer_custom)
            .setView(ScrollView(context).apply { addView(layout) })
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val configuration = Configuration(
                    millis(min),
                    millis(max),
                    millis(start),
                    millis(rebuffer),
                    memory.text.toString().toIntOrNull() ?: -1,
                    ahead.text.toString().toIntOrNull() ?: -1,
                    unmetered.isChecked
                )
                if (PlaybackBufferSettings.saveCustom(preferences, configuration)) {
                    notifyChanged()
                    dialog.dismiss()
                } else {
                    error.setText(R.string.playback_buffer_invalid)
                }
            }
        }
        dialog.show()
    }

    private fun seconds(value: Int) = (value / 1000.0).toString()
    private fun millis(field: EditText): Int {
        val seconds = field.text.toString().replace(',', '.').toDoubleOrNull() ?: return -1
        return if (seconds.isFinite() && seconds in 0.0..120.0) (seconds * 1000).toInt() else -1
    }
}
