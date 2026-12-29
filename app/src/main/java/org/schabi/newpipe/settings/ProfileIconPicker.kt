// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.settings

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.TextView
import androidx.preference.ListPreference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.profiles.ProfileIcon

internal object ProfileIconPicker {
    @JvmStatic
    fun show(context: Context, preference: ListPreference) {
        val dialog = MaterialAlertDialogBuilder(context)
        val values = preference.entryValues
        val adapter = object : ArrayAdapter<CharSequence>(dialog.context, android.R.layout.simple_list_item_single_choice, preference.entries) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = super.getView(position, convertView, parent) as TextView
                val icon = ProfileIcon.fromKey(values[position].toString())
                row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon.drawableRes, 0, 0, 0)
                row.compoundDrawablePadding = (12 * row.resources.displayMetrics.density).toInt()
                return row
            }
        }
        dialog.setTitle(preference.title)
            .setSingleChoiceItems(adapter, preference.findIndexOfValue(preference.value)) { picker, position ->
                val key = values[position].toString()
                if (key != preference.value && preference.callChangeListener(key)) preference.value = key
                picker.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
