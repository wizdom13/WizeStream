/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.appearance

import android.content.Context
import android.content.SharedPreferences
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.preference.SeekBarPreference
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.themes.LiquidAppearance
import org.schabi.newpipe.themes.LiquidMotion
import org.schabi.newpipe.themes.LiquidSurfaces
import org.schabi.newpipe.themes.MotionStyle
import org.schabi.newpipe.themes.SurfaceStyle
import org.schabi.newpipe.util.KEY_THEME_CHANGE

/** All appearance changes are local presentation settings, not changes to the theme recipe. */
object LiquidAppearancePreferences {
    @JvmStatic
    fun bind(fragment: PreferenceFragmentCompat) {
        val context = fragment.requireContext()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val style = requireNotNull(fragment.findPreference<ListPreference>(LiquidAppearance.STYLE_KEY))
        val motion = requireNotNull(fragment.findPreference<ListPreference>(LiquidAppearance.MOTION_KEY))
        val transparency = requireNotNull(fragment.findPreference<SeekBarPreference>(LiquidAppearance.TRANSPARENCY_KEY))
        val blur = requireNotNull(fragment.findPreference<SwitchPreferenceCompat>(LiquidAppearance.BLUR_KEY))
        val preview = requireNotNull(fragment.findPreference<Preference>("liquid_appearance_preview"))
        fun refresh() {
            val current = LiquidAppearance.read(context)
            style.value = current.surface.value
            motion.value = current.motion.value
            transparency.value = current.transparency
            blur.isChecked = current.blur
            val glass = current.surface == SurfaceStyle.GLASS
            transparency.isEnabled = glass
            blur.isEnabled = glass
            blur.setSummary(
                if (LiquidAppearance.canBlur(context, current.copy(blur = true))) {
                    R.string.liquid_blur_summary
                } else {
                    R.string.liquid_blur_fallback
                }
            )
            preview.summary = context.getString(R.string.liquid_preview_summary, style.entry, motion.entry)
        }
        fun redrawSettings() {
            if (fragment.view != null) fragment.listView.adapter?.notifyDataSetChanged()
        }

        refresh()
        style.setOnPreferenceChangeListener { _, value ->
            val selected = SurfaceStyle.entries.firstOrNull { it.value == value } ?: return@setOnPreferenceChangeListener false
            change(prefs) { putString(LiquidAppearance.STYLE_KEY, selected.value) }
            refresh()
            // Apply the modal shape overlay on a fresh themed activity. The underlying
            // main activity also recreates via its existing theme-change flag on return.
            fragment.view?.post { if (fragment.isAdded) fragment.requireActivity().recreate() }
            false
        }
        motion.setOnPreferenceChangeListener { _, value ->
            val selected = MotionStyle.entries.firstOrNull { it.value == value } ?: return@setOnPreferenceChangeListener false
            change(prefs) { putString(LiquidAppearance.MOTION_KEY, selected.value) }
            refresh()
            false
        }
        transparency.setOnPreferenceChangeListener { _, value ->
            val selected = (value as? Int ?: return@setOnPreferenceChangeListener false).coerceIn(0, 100)
            change(prefs) { putInt(LiquidAppearance.TRANSPARENCY_KEY, selected) }
            refresh()
            redrawSettings()
            false
        }
        blur.setOnPreferenceChangeListener { _, value ->
            val selected = value as? Boolean ?: return@setOnPreferenceChangeListener false
            change(prefs) { putBoolean(LiquidAppearance.BLUR_KEY, selected) }
            refresh()
            false
        }
        preview.setOnPreferenceClickListener {
            showPreview(fragment.requireContext())
            true
        }
    }

    private fun change(preferences: SharedPreferences, edit: SharedPreferences.Editor.() -> Unit) {
        preferences.edit().apply(edit).putBoolean(KEY_THEME_CHANGE, true).apply()
    }

    private fun showPreview(context: Context) {
        val builder = MaterialAlertDialogBuilder(context)
        val themed = builder.context
        val density = themed.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()
        fun surface(view: View, radius: Float) {
            val background = LiquidSurfaces.chrome(themed, radius)
            if (background != null) {
                view.background = background
            } else {
                view.setBackgroundColor(MaterialColors.getColor(themed, com.google.android.material.R.attr.colorSurfaceContainerHigh, 0xff222222.toInt()))
            }
        }
        val container = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val card = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            surface(this, 22f)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        card.addView(
            TextView(themed).apply {
                setText(R.string.liquid_preview_example_title)
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            }
        )
        card.addView(
            TextView(themed).apply {
                setText(R.string.liquid_preview_example_subtitle)
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            }
        )
        val nav = LinearLayout(themed).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            surface(this, 24f)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val controls = listOf(R.string.liquid_preview_home, R.string.liquid_preview_library, R.string.liquid_preview_player).map { label ->
            MaterialButton(themed, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                setText(label)
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(3), paddingTop, dp(3), paddingBottom)
                nav.addView(this, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                LiquidMotion.bindPress(this)
            }
        }
        controls.forEach { button ->
            button.setOnClickListener {
                controls.forEach { it.isSelected = it === button }
                LiquidMotion.pulse(button)
            }
        }
        container.addView(card)
        container.addView(
            nav,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            }
        )
        container.addView(
            TextView(themed).apply {
                setText(R.string.liquid_preview_explanation)
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
                setPadding(0, dp(12), 0, 0)
            }
        )
        builder.setTitle(R.string.liquid_preview).setView(container).setPositiveButton(R.string.ok, null).show()
    }
}
