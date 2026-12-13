/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.themes

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.PowerManager
import androidx.preference.PreferenceManager

enum class SurfaceStyle(val value: String) {
    CLASSIC("classic"),
    GLASS("glass"),
    MINIMAL("minimal")
}

enum class MotionStyle(val value: String) {
    STANDARD("standard"),
    BUBBLE("bubble"),
    SMOOTH("smooth"),
    NONE("none")
}

data class LiquidAppearanceSettings(
    val surface: SurfaceStyle = SurfaceStyle.CLASSIC,
    val transparency: Int = 65,
    val blur: Boolean = true,
    val motion: MotionStyle = MotionStyle.STANDARD
)

/** Presentation preferences are independent of the active palette and imported theme pack. */
object LiquidAppearance {
    const val STYLE_KEY = "liquid_appearance_style"
    const val TRANSPARENCY_KEY = "liquid_appearance_transparency"
    const val BLUR_KEY = "liquid_appearance_blur"
    const val MOTION_KEY = "liquid_appearance_motion"

    @JvmStatic
    fun read(context: Context): LiquidAppearanceSettings = read(PreferenceManager.getDefaultSharedPreferences(context))

    internal fun read(preferences: SharedPreferences): LiquidAppearanceSettings {
        val style = runCatching { preferences.getString(STYLE_KEY, null) }.getOrNull()
        val motion = runCatching { preferences.getString(MOTION_KEY, null) }.getOrNull()
        val surface = SurfaceStyle.entries.firstOrNull { it.value == style } ?: SurfaceStyle.CLASSIC
        return LiquidAppearanceSettings(
            surface = surface,
            transparency = runCatching { preferences.getInt(TRANSPARENCY_KEY, 65) }.getOrDefault(65).coerceIn(0, 100),
            blur = runCatching { preferences.getBoolean(BLUR_KEY, true) }.getOrDefault(true),
            motion = MotionStyle.entries.firstOrNull { it.value == motion }
                ?: if (surface == SurfaceStyle.GLASS) MotionStyle.BUBBLE else MotionStyle.STANDARD
        )
    }

    internal fun lowRam(context: Context): Boolean = (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice != false

    internal fun powerSaving(context: Context): Boolean = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true

    internal fun canBlur(context: Context, settings: LiquidAppearanceSettings = read(context)): Boolean {
        return settings.surface == SurfaceStyle.GLASS && settings.blur &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !lowRam(context) && !powerSaving(context) &&
            !org.schabi.newpipe.util.DeviceUtils.isTv(context)
    }
}
