package org.schabi.newpipe.download.schedule

import android.app.Dialog
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceDialogFragmentCompat
import androidx.preference.PreferenceManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textview.MaterialTextView
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import org.schabi.newpipe.R

/** Keeps the window draft and its child pickers together until the outer confirmation. */
class DownloadWindowDialog : PreferenceDialogFragmentCompat() {
    private var enabled = false
    private var start = 0
    private var end = 360
    private var unmetered = true
    private var charging = false
    private var startButton: MaterialButton? = null
    private var endButton: MaterialButton? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = PreferenceManager.getDefaultSharedPreferences(requireContext())
        enabled = savedInstanceState?.getBoolean(DownloadWindow.ENABLED) ?: prefs.getBoolean(DownloadWindow.ENABLED, false)
        start = (savedInstanceState?.getInt(DownloadWindow.START) ?: prefs.getInt(DownloadWindow.START, 0)).coerceIn(0, 1439)
        end = (savedInstanceState?.getInt(DownloadWindow.END) ?: prefs.getInt(DownloadWindow.END, 360)).coerceIn(0, 1439)
        unmetered = savedInstanceState?.getBoolean(DownloadWindow.UNMETERED) ?: prefs.getBoolean(DownloadWindow.UNMETERED, true)
        charging = savedInstanceState?.getBoolean(DownloadWindow.CHARGING) ?: prefs.getBoolean(DownloadWindow.CHARGING, false)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = MaterialAlertDialogBuilder(requireContext())
        val content = LinearLayout(builder.context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            val verticalPadding = (8 * resources.displayMetrics.density).toInt()
            setPaddingRelative(padding, verticalPadding, padding, verticalPadding)
        }
        content.addView(
            MaterialTextView(builder.context).apply {
                setText(R.string.download_window_explanation)
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            }
        )
        fun check(label: Int, value: Boolean, update: (Boolean) -> Unit) {
            content.addView(
                MaterialCheckBox(builder.context).apply {
                    setText(label)
                    isChecked = value
                    setOnCheckedChangeListener { _, checked -> update(checked) }
                }
            )
        }
        check(R.string.download_window_enable, enabled) { enabled = it }
        startButton = MaterialButton(builder.context).apply {
            setOnClickListener { showTime(START_PICKER_TAG, start, R.string.download_window_start) }
            content.addView(this)
        }
        endButton = MaterialButton(builder.context).apply {
            setOnClickListener { showTime(END_PICKER_TAG, end, R.string.download_window_end) }
            content.addView(this)
        }
        updateLabels()
        check(R.string.download_window_unmetered, unmetered) { unmetered = it }
        check(R.string.download_window_charging, charging) { charging = it }
        val scroll = ScrollView(builder.context).apply {
            addView(content)
        }
        return builder.setTitle(R.string.download_window_title)
            .setView(scroll)
            .setPositiveButton(R.string.ok, this)
            .setNegativeButton(R.string.cancel, this)
            .create()
    }

    override fun onStart() {
        super.onStart()
        listOf(START_PICKER_TAG, END_PICKER_TAG).forEach { tag ->
            (childFragmentManager.findFragmentByTag(tag) as? MaterialTimePicker)?.let { bindTime(it, tag) }
        }
    }

    private fun showTime(tag: String, minute: Int, label: Int) {
        if (childFragmentManager.isStateSaved || childFragmentManager.findFragmentByTag(tag) != null) return
        val picker = MaterialTimePicker.Builder()
            .setTimeFormat(TimeFormat.CLOCK_24H)
            .setHour(minute / 60)
            .setMinute(minute % 60)
            .setTitleText(getString(label, DownloadWindowPreference.formatTime(minute)))
            .build()
        bindTime(picker, tag)
        picker.show(childFragmentManager, tag)
    }

    private fun bindTime(picker: MaterialTimePicker, tag: String) {
        picker.clearOnPositiveButtonClickListeners()
        picker.addOnPositiveButtonClickListener {
            val minute = picker.hour * 60 + picker.minute
            if (tag == START_PICKER_TAG) start = minute else end = minute
            updateLabels()
        }
    }

    private fun updateLabels() {
        startButton?.text = getString(R.string.download_window_start, DownloadWindowPreference.formatTime(start))
        endButton?.text = getString(R.string.download_window_end, DownloadWindowPreference.formatTime(end))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(DownloadWindow.ENABLED, enabled)
        outState.putInt(DownloadWindow.START, start)
        outState.putInt(DownloadWindow.END, end)
        outState.putBoolean(DownloadWindow.UNMETERED, unmetered)
        outState.putBoolean(DownloadWindow.CHARGING, charging)
    }

    override fun onDestroyView() {
        startButton = null
        endButton = null
        super.onDestroyView()
    }

    override fun onDialogClosed(positiveResult: Boolean) {
        if (positiveResult) {
            (preference as DownloadWindowPreference).saveWindow(enabled, start, end, unmetered, charging)
        }
    }

    companion object {
        internal const val TAG = "androidx.preference.PreferenceFragment.DIALOG"
        internal const val START_PICKER_TAG = "download_window_start_picker"
        internal const val END_PICKER_TAG = "download_window_end_picker"

        @JvmStatic
        @Suppress("DEPRECATION")
        fun show(owner: Fragment, preference: DownloadWindowPreference) {
            val manager = owner.parentFragmentManager
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            DownloadWindowDialog().apply {
                arguments = Bundle().apply { putString("key", preference.key) }
                setTargetFragment(owner, 0)
            }.show(manager, TAG)
        }
    }
}
