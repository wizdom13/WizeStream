/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.themes

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors

/** Rounded, palette-derived surfaces. No per-frame allocation or software sampling is required. */
object LiquidSurfaces {
    internal fun requestedOpacity(transparency: Int): Int = 95 - transparency.coerceIn(0, 100) * 25 / 100

    /** Both extremes of an arbitrary backdrop must keep text on the same side of its luminance. */
    internal fun safeOpacity(surface: Int, foreground: Int, requested: Int): Int {
        val base = ColorUtils.setAlphaComponent(surface, 255)
        val ink = ColorUtils.setAlphaComponent(foreground, 255)
        val inkLuminance = ColorUtils.calculateLuminance(ink)
        for (percent in requested.coerceIn(70, 100)..100) {
            val tinted = ColorUtils.setAlphaComponent(base, percent * 255 / 100)
            val dark = ColorUtils.compositeColors(tinted, Color.BLACK)
            val light = ColorUtils.compositeColors(tinted, Color.WHITE)
            val sameSide = (ColorUtils.calculateLuminance(dark) > inkLuminance) ==
                (ColorUtils.calculateLuminance(light) > inkLuminance)
            if (sameSide && ColorUtils.calculateContrast(ink, dark) >= 4.5 &&
                ColorUtils.calculateContrast(ink, light) >= 4.5
            ) {
                return percent
            }
        }
        return 100
    }

    internal fun chromeOpacity(context: Context, settings: LiquidAppearanceSettings): Int {
        val surface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, Color.BLACK)
        val ink = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
        return safeOpacity(surface, ink, requestedOpacity(settings.transparency))
    }

    @JvmStatic
    fun chrome(context: Context, radiusDp: Float): GradientDrawable? = create(context, LiquidAppearance.read(context), radiusDp)

    internal fun create(context: Context, settings: LiquidAppearanceSettings, radiusDp: Float): GradientDrawable? {
        if (settings.surface == SurfaceStyle.CLASSIC) return null
        val surface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, Color.BLACK)
        val ink = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
        val accent = MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimary, surface)
        val density = context.resources.displayMetrics.density
        val minimal = settings.surface == SurfaceStyle.MINIMAL
        val proposed = if (minimal) surface else ColorUtils.blendARGB(surface, accent, 0.06f)
        val highlight = if (ColorUtils.calculateContrast(ColorUtils.setAlphaComponent(ink, 255), ColorUtils.setAlphaComponent(proposed, 255)) >= 4.5) proposed else surface
        val opacity = if (minimal || LiquidAppearance.lowRam(context) || LiquidAppearance.powerSaving(context)) {
            100
        } else {
            maxOf(safeOpacity(surface, ink, requestedOpacity(settings.transparency)), safeOpacity(highlight, ink, requestedOpacity(settings.transparency)))
        }
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(ColorUtils.setAlphaComponent(highlight, opacity * 255 / 100), ColorUtils.setAlphaComponent(surface, opacity * 255 / 100))
        ).apply {
            cornerRadius = if (minimal) 8f * density else radiusDp * density
            if (!minimal) setStroke(maxOf(1, density.toInt()), ColorUtils.setAlphaComponent(ink, 40))
        }
    }

    /** Keep native press/focus feedback even when the content uses a rounded glass surface. */
    @JvmStatic
    fun card(context: Context, radii: FloatArray, rippleColor: Int): RippleDrawable? {
        val content = chrome(context, 20f) ?: return null
        content.cornerRadii = radii
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadii = radii
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }
}
