/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.themes

import android.content.Context
import org.schabi.newpipe.R

/** Modal surfaces remain palette-backed for reliable text contrast on any screen or video. */
object LiquidThemeOverlay {
    @JvmStatic
    fun apply(context: Context) {
        when (LiquidAppearance.read(context).surface) {
            SurfaceStyle.GLASS -> context.theme.applyStyle(R.style.ThemeOverlay_wizestream_LiquidGlass, true)
            SurfaceStyle.MINIMAL -> context.theme.applyStyle(R.style.ThemeOverlay_wizestream_MinimalAppearance, true)
            SurfaceStyle.CLASSIC -> Unit
        }
    }
}
