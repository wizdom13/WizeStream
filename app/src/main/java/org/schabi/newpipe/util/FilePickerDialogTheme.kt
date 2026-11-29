/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.util

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.view.ContextThemeWrapper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.shape.MaterialShapeDrawable
import org.schabi.newpipe.R

/** Material surfaces for the legacy picker without replacing its AppCompat toolbar theme. */
object FilePickerDialogTheme {
    fun createBuilder(context: Context): MaterialAlertDialogBuilder {
        val theme = when {
            ThemeHelper.isBlackThemeSelected(context) -> R.style.FilePickerAlertDialogThemeBlack
            ThemeHelper.isLightThemeSelected(context) -> R.style.FilePickerAlertDialogThemeLight
            else -> R.style.FilePickerAlertDialogThemeDark
        }
        val dialogContext = ContextThemeWrapper(context, theme)
        ThemeHelper.applyThemeColor(dialogContext)
        return MaterialAlertDialogBuilder(dialogContext)
    }

    @JvmStatic
    fun applyToFloatingWindow(activity: Activity) {
        val window = activity.window
        if (!window.isFloating) return
        val decor = window.decorView
        val padding = Rect(decor.paddingLeft, decor.paddingTop, decor.paddingRight, decor.paddingBottom)
        val background = createBuilder(activity).background ?: return
        (background as? MaterialShapeDrawable)?.elevation = decor.elevation
        window.setBackgroundDrawable(background)
        // Keep NNF's tablet window geometry while clipping the toolbar and content to its corners.
        decor.setPadding(padding.left, padding.top, padding.right, padding.bottom)
        decor.clipToOutline = true
    }
}
