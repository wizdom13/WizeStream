/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.views

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import androidx.core.widget.ImageViewCompat
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.util.Locale
import org.schabi.newpipe.R

/** A reusable, draft-only picker; the caller owns persistence and the enclosing dialog. */
internal class AccentColorPicker(private val context: Context) {
    private var dialog: AlertDialog? = null

    fun show(current: Int?, selected: (Int?) -> Unit) {
        close()
        val presets = listOf(
            R.string.accent_color_blue to 0xFF4285F4.toInt(),
            R.string.accent_color_green to 0xFF34A853.toInt(),
            R.string.accent_color_yellow to 0xFFFBBC04.toInt(),
            R.string.accent_color_red to 0xFFEA4335.toInt(),
            R.string.accent_color_purple to 0xFFA855F7.toInt(),
            R.string.accent_color_teal to 0xFF14B8A6.toInt(),
            R.string.accent_color_orange to 0xFFF97316.toInt()
        )
        val background = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurfaceContainerHigh, Color.WHITE)
        val labels: MutableList<CharSequence> = presets.map { (label, color) ->
            SpannableString("●  " + context.getString(label)).apply {
                setSpan(ForegroundColorSpan(readable(color, background, 3.0)), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }.toMutableList()
        labels.add(context.getString(R.string.accent_color_custom))
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.accent_color_title)
            .setSingleChoiceItems(labels.toTypedArray(), presets.indexOfFirst { it.second == current }) { picker, which ->
                picker.dismiss()
                if (which == presets.size) {
                    showCustom(current, selected)
                } else {
                    selected(presets[which].second)
                }
            }
            .setNeutralButton(R.string.accent_color_default) { _, _ -> selected(null) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showCustom(current: Int?, selected: (Int?) -> Unit) {
        val input = TextInputEditText(context).apply {
            setSingleLine(true)
            setText(current?.let(::format).orEmpty())
            setSelection(length())
        }
        val field = TextInputLayout(context).apply {
            hint = context.getString(R.string.accent_color_hex_hint)
            addView(input)
        }
        val container = FrameLayout(context).apply {
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding / 2, padding, 0)
            addView(field)
        }
        val custom = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.accent_color_custom)
            .setView(container)
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog = custom
        custom.show()
        custom.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val color = parse(input.text.toString())
            if (color == null) {
                field.error = context.getString(R.string.accent_color_invalid)
            } else {
                selected(color)
                custom.dismiss()
            }
        }
    }

    fun close() {
        dialog?.dismiss()
        dialog = null
    }

    companion object {
        private val hex = Regex("#?[0-9a-fA-F]{6}")

        fun parse(value: String): Int? {
            val trimmed = value.trim()
            if (!hex.matches(trimmed)) return null
            return Color.parseColor("#" + trimmed.removePrefix("#"))
        }

        fun format(color: Int): String = String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF)

        /** Preserve the hue when possible; blend only as far as needed to reach contrast. */
        fun readable(color: Int, surface: Int, minimum: Double): Int {
            val background = ColorUtils.setAlphaComponent(surface, 255)
            val foreground = ColorUtils.setAlphaComponent(color, 255)
            if (ColorUtils.calculateContrast(foreground, background) >= minimum) return foreground
            val blackContrast = ColorUtils.calculateContrast(Color.BLACK, background)
            val whiteContrast = ColorUtils.calculateContrast(Color.WHITE, background)
            val target = if (blackContrast >= whiteContrast) Color.BLACK else Color.WHITE
            var low = 0f
            var high = 1f
            repeat(12) {
                val middle = (low + high) / 2
                if (ColorUtils.calculateContrast(ColorUtils.blendARGB(foreground, target, middle), background) >= minimum) {
                    high = middle
                } else {
                    low = middle
                }
            }
            return ColorUtils.blendARGB(foreground, target, high)
        }

        fun bindGroupColors(icon: ImageView, title: TextView, color: Int?) {
            val surface = MaterialColors.getColor(icon, com.google.android.material.R.attr.colorSurface)
            val variant = MaterialColors.getColor(title, com.google.android.material.R.attr.colorSurfaceVariant)
            val iconDefault = MaterialColors.getColor(icon, com.google.android.material.R.attr.colorOnSurfaceVariant)
            val titleDefault = MaterialColors.getColor(title, com.google.android.material.R.attr.colorPrimary)
            // Always restore theme defaults on recycled rows without a custom color.
            ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(color?.let { readable(it, surface, 3.0) } ?: iconDefault))
            title.setTextColor(color?.let { readable(it, variant, 4.5) } ?: titleDefault)
        }
    }
}
