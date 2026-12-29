// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.settings

import android.content.Context
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import org.schabi.newpipe.R
import org.schabi.newpipe.player.helper.SubtitleAppearance

internal object SubtitleAppearanceDialog {
    @JvmStatic
    fun show(context: Context) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val initial = SubtitleAppearance.read(context) ?: SubtitleAppearance(100, 1, "FFFFFF")
        val size = TextView(context)
        val slider = Slider(context).apply {
            valueFrom = 50f
            valueTo = 200f
            stepSize = 1f
            value = initial.percent.toFloat()
        }
        val background = Spinner(context).apply {
            adapter = ArrayAdapter.createFromResource(
                context,
                R.array.subtitle_appearance_backgrounds,
                android.R.layout.simple_spinner_dropdown_item
            )
            setSelection(initial.background)
        }
        val color = EditText(context).apply {
            setSingleLine()
            setHint(R.string.subtitle_appearance_color)
            setText("#" + initial.hex)
        }
        val preview = TextView(context).apply {
            setText(R.string.subtitle_appearance_sample)
            gravity = android.view.Gravity.CENTER
        }
        val layout = LinearLayout(context).apply {
            val inset = (20 * resources.displayMetrics.density).toInt()
            setPadding(inset, inset, inset, inset)
            orientation = LinearLayout.VERTICAL
            addView(size)
            addView(slider)
            addView(background)
            addView(TextView(context).apply { setText(R.string.subtitle_appearance_color) })
            addView(color)
            addView(preview)
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.subtitle_appearance_title)
            .setView(ScrollView(context).apply { addView(layout) })
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.subtitle_appearance_reset) { _, _ ->
                prefs.edit().remove(SubtitleAppearance.KEY).apply()
            }
            .setPositiveButton(android.R.string.ok, null)
            .show()
        val save = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
        fun refresh() {
            val percent = slider.value.toInt()
            size.text = context.getString(R.string.subtitle_appearance_size, percent)
            slider.contentDescription = size.text
            val style = SubtitleAppearance.parse("$percent,${background.selectedItemPosition},${color.text}")
            save.isEnabled = style != null
            color.error = if (style == null) context.getString(R.string.subtitle_appearance_invalid) else null
            if (style == null) return
            preview.textSize = percent * 0.18f
            preview.setTextColor(style.foreground)
            preview.setBackgroundColor(style.backdrop)
            preview.setShadowLayer(3f, 0f, 0f, style.edge)
            save.setOnClickListener {
                prefs.edit().putString(SubtitleAppearance.KEY, style.encode()).apply()
                dialog.dismiss()
            }
        }
        background.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>, view: android.view.View?, position: Int, id: Long) = refresh()
            override fun onNothingSelected(parent: android.widget.AdapterView<*>) = Unit
        }
        slider.addOnChangeListener { _, _, _ -> refresh() }
        color.doAfterTextChanged { refresh() }
        refresh()
    }
}
