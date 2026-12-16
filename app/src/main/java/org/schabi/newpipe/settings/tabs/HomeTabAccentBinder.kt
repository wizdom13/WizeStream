/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.Spannable
import android.text.SpannableString
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatImageView
import androidx.appcompat.widget.AppCompatTextView
import androidx.appcompat.widget.TooltipCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.MenuItemCompat
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.TextViewCompat
import com.google.android.material.color.MaterialColors
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.tabs.TabLayout
import org.schabi.newpipe.R
import org.schabi.newpipe.views.AccentColorPicker

/** Color presentation only; keep Material selection, focus, labels and default tint states. */
object HomeTabAccentBinder {
    @JvmStatic
    fun bindTab(tab: TabLayout.Tab, title: CharSequence, icon: Int, mode: HomeTabPresentation.DisplayMode, color: Int?) {
        HomeTabTooltipBinder.bind(tab, title, icon, mode)
        if (color == null) {
            if (tab.customView is AccentTabView) tab.setCustomView(null as View?)
            return
        }
        val view = tab.customView as? AccentTabView ?: AccentTabView(tab.view.context)
        view.bind(title, icon, mode, color)
        if (tab.customView !== view) tab.setCustomView(view)
        tab.setContentDescription(title)
        if (mode == HomeTabPresentation.DisplayMode.DEFAULT || mode == HomeTabPresentation.DisplayMode.ICON_ONLY) {
            TooltipCompat.setTooltipText(tab.view, title)
        }
    }

    private data class OriginalTint(val tint: ColorStateList?)

    @JvmStatic
    fun prepareNavigation(navigation: NavigationBarView, colors: List<Int?>) {
        val original = navigation.getTag(R.id.home_tab_original_navigation_tint) as? OriginalTint
            ?: OriginalTint(navigation.itemIconTintList).also { navigation.setTag(R.id.home_tab_original_navigation_tint, it) }
        val target = if (colors.any { it != null }) null else original.tint
        if (navigation.itemIconTintList != target) navigation.itemIconTintList = target
    }

    @JvmStatic
    fun bindNavigationItem(navigation: NavigationBarView, item: MenuItem, color: Int?, iconRes: Int) {
        applyNavigationAccent(navigation, item, color)
        // NavigationBarItemView clones and caches the first drawable supplied by the menu.
        // Set its tint before installing the icon, including for the last menu entry.
        if (iconRes != 0) item.setIcon(iconRes)
    }

    private fun applyNavigationAccent(navigation: NavigationBarView, item: MenuItem, color: Int?) {
        if (navigation.itemIconTintList != null && color == null) return
        val defaultTint = (navigation.getTag(R.id.home_tab_original_navigation_tint) as? OriginalTint)?.tint
        if (color == null) {
            MenuItemCompat.setIconTintList(item, defaultTint)
            return
        }
        val surface = MaterialColors.getColor(navigation, com.google.android.material.R.attr.colorSurface)
        val background = composite(MaterialColors.getColor(navigation, R.attr.main_navigation_background_color), surface)
        val checked = intArrayOf(android.R.attr.state_checked, android.R.attr.state_enabled)
        val indicator = if (navigation.isItemActiveIndicatorEnabled) {
            navigation.itemActiveIndicatorColor?.getColorForState(checked, background) ?: background
        } else {
            background
        }
        val tint = ColorStateList(
            arrayOf(checked, intArrayOf(android.R.attr.state_selected, android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(
                AccentColorPicker.readable(color, composite(indicator, background), 3.0),
                AccentColorPicker.readable(color, composite(indicator, background), 3.0),
                AccentColorPicker.readable(color, background, 3.0)
            )
        )
        MenuItemCompat.setIconTintList(item, tint)
        val title = SpannableString(item.title ?: "")
        if (title.isNotEmpty()) {
            title.setSpan(
                ForegroundColorSpan(AccentColorPicker.readable(color, background, 4.5)),
                0,
                title.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        item.title = title
    }

    @JvmStatic
    fun bindPickerButton(button: ImageView, color: Int?) {
        val surface = MaterialColors.getColor(button, com.google.android.material.R.attr.colorSurfaceContainerLow)
        val defaultTint = MaterialColors.getColor(button, com.google.android.material.R.attr.colorOnSurfaceVariant)
        ImageViewCompat.setImageTintList(button, ColorStateList.valueOf(color?.let { AccentColorPicker.readable(it, surface, 3.0) } ?: defaultTint))
    }

    private fun composite(foreground: Int, background: Int): Int = ColorUtils.compositeColors(foreground, ColorUtils.setAlphaComponent(background, 255))

    private class AccentTabView(context: Context) : LinearLayout(context) {
        private val icon = AppCompatImageView(context)
        private val label = AppCompatTextView(context)

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            val iconSize = (24 * resources.displayMetrics.density).toInt()
            addView(icon, LayoutParams(iconSize, iconSize))
            TextViewCompat.setTextAppearance(label, com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
            label.gravity = Gravity.CENTER
            label.maxLines = 2
            label.maxWidth = (160 * resources.displayMetrics.density).toInt()
            label.ellipsize = TextUtils.TruncateAt.END
            addView(label, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }

        fun bind(title: CharSequence, iconRes: Int, mode: HomeTabPresentation.DisplayMode, color: Int) {
            val surface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface)
            val background = composite(surface, Color.WHITE)
            icon.visibility = if (mode == HomeTabPresentation.DisplayMode.TEXT_ONLY) View.GONE else View.VISIBLE
            icon.setImageResource(iconRes)
            ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(AccentColorPicker.readable(color, background, 3.0)))
            label.visibility = if (mode == HomeTabPresentation.DisplayMode.ICON_AND_TEXT || mode == HomeTabPresentation.DisplayMode.TEXT_ONLY) View.VISIBLE else View.GONE
            label.text = title
            label.setTextColor(AccentColorPicker.readable(color, background, 4.5))
        }
    }
}
