/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.settings.tabs

import android.graphics.drawable.Drawable
import androidx.annotation.DrawableRes
import com.google.android.material.tabs.TabLayout

/** Retain accessible titles in every Home tab presentation mode. */
object HomeTabTooltipBinder {
    @JvmStatic
    @JvmOverloads
    fun bind(
        tab: TabLayout.Tab,
        title: CharSequence,
        @DrawableRes icon: Int,
        mode: HomeTabPresentation.DisplayMode = HomeTabPresentation.DisplayMode.DEFAULT
    ) {
        // A content description alone does not necessarily override a tab's tooltip text.
        // Update the backing title and hide the text label without hiding it from accessibility.
        tab.setText(title)
        tab.setTabLabelVisibility(
            if (mode == HomeTabPresentation.DisplayMode.DEFAULT || mode == HomeTabPresentation.DisplayMode.ICON_ONLY) {
                TabLayout.TAB_LABEL_VISIBILITY_UNLABELED
            } else {
                TabLayout.TAB_LABEL_VISIBILITY_LABELED
            }
        )
        tab.setContentDescription(title)
        if (mode == HomeTabPresentation.DisplayMode.TEXT_ONLY) {
            tab.setIcon(null as Drawable?)
        } else {
            tab.setIcon(icon)
        }
    }
}
