package org.schabi.newpipe.local.feed

import android.app.Dialog
import android.os.Bundle
import android.widget.LinearLayout
import androidx.core.content.edit
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textview.MaterialTextView
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import org.schabi.newpipe.R

/** Owns unconfirmed feed visibility changes, including a restored date picker. */
class FeedVisibilityDialog : DialogFragment() {
    private lateinit var checked: BooleanArray
    private var selectedDate: LocalDate? = null
    private var dateButton: MaterialButton? = null
    private var clearButton: MaterialButton? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val state = savedInstanceState ?: requireArguments()
        checked = requireNotNull(state.getBooleanArray(CHECKED))
        selectedDate = if (state.containsKey(DATE)) LocalDate.ofEpochDay(state.getLong(DATE)) else null
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = MaterialAlertDialogBuilder(requireContext())
        val context = builder.context
        val titles = requireNotNull(requireArguments().getIntArray(TITLES))
        dateButton = MaterialButton(context).apply { setOnClickListener { showDatePicker() } }
        clearButton = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.feed_date_filter_clear)
            setOnClickListener {
                selectedDate = null
                updateDateControls()
            }
        }
        updateDateControls()
        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPaddingRelative(padding, 0, padding, 0)
            addView(
                MaterialTextView(context).apply {
                    setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
                    text = getString(R.string.feed_default_visibility_help, getString(R.string.filter_all_visible))
                }
            )
            addView(dateButton)
            addView(clearButton)
        }
        val dialog = builder.setTitle(R.string.feed_default_visibility_title)
            .setMultiChoiceItems(titles.map(::getString).toTypedArray(), checked) { _, which, value -> checked[which] = value }
            .setPositiveButton(R.string.ok) { _, _ -> save() }
            .setNegativeButton(R.string.cancel, null)
            .create()
        // Keep the explanation and date controls in the choices' scrolling viewport.
        dialog.listView.addFooterView(controls, null, false)
        return dialog
    }

    override fun onStart() {
        super.onStart()
        @Suppress("UNCHECKED_CAST")
        val picker = childFragmentManager.findFragmentByTag(DATE_PICKER_TAG) as? MaterialDatePicker<Long>
        picker?.let(::bindDatePicker)
    }

    private fun showDatePicker() {
        if (childFragmentManager.isStateSaved || childFragmentManager.findFragmentByTag(DATE_PICKER_TAG) != null) return
        val picker = MaterialDatePicker.Builder.datePicker()
            .setTitleText(R.string.feed_date_filter)
            .setSelection(toPickerMillis(selectedDate ?: LocalDate.now()))
            .build()
        bindDatePicker(picker)
        picker.show(childFragmentManager, DATE_PICKER_TAG)
    }

    private fun bindDatePicker(picker: MaterialDatePicker<Long>) {
        picker.clearOnPositiveButtonClickListeners()
        picker.addOnPositiveButtonClickListener {
            selectedDate = fromPickerMillis(it)
            updateDateControls()
        }
    }

    private fun updateDateControls() {
        val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        dateButton?.text = selectedDate?.let { getString(R.string.feed_date_filter_selected, it.format(formatter)) }
            ?: getString(R.string.feed_date_filter)
        clearButton?.isVisible = selectedDate != null
    }

    private fun save() {
        val keys = requireNotNull(requireArguments().getIntArray(KEYS))
        PreferenceManager.getDefaultSharedPreferences(requireContext()).edit {
            keys.forEachIndexed { index, key -> putBoolean(getString(key), checked[index]) }
            val dateKey = getString(R.string.feed_date_filter_epoch_day_key)
            val date = selectedDate
            if (date == null) remove(dateKey) else putLong(dateKey, date.toEpochDay())
        }
        parentFragmentManager.setFragmentResult(RESULT_KEY, Bundle.EMPTY)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBooleanArray(CHECKED, checked)
        selectedDate?.let { outState.putLong(DATE, it.toEpochDay()) }
    }

    override fun onDestroyView() {
        dateButton = null
        clearButton = null
        super.onDestroyView()
    }

    companion object {
        internal const val RESULT_KEY = "feed_visibility_confirmed"
        internal const val TAG = "feed_visibility"
        internal const val DATE_PICKER_TAG = "feed_visibility_date"
        private const val TITLES = "titles"
        private const val KEYS = "keys"
        private const val CHECKED = "checked"
        private const val DATE = "date"

        internal fun toPickerMillis(date: LocalDate): Long = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        internal fun fromPickerMillis(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC).toLocalDate()

        fun show(owner: Fragment, titles: IntArray, keys: IntArray, checked: BooleanArray, date: LocalDate?) {
            val manager = owner.childFragmentManager
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            FeedVisibilityDialog().apply {
                arguments = Bundle().apply {
                    putIntArray(TITLES, titles)
                    putIntArray(KEYS, keys)
                    putBooleanArray(CHECKED, checked)
                    date?.let { putLong(DATE, it.toEpochDay()) }
                }
            }.show(manager, TAG)
        }
    }
}
