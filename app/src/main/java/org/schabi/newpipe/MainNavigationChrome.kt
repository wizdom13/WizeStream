/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe

import android.view.View
import android.view.ViewGroup
import org.schabi.newpipe.databinding.ActivityMainBinding
import org.schabi.newpipe.views.MainNavigationGeometry

/** Owns the inflated main layout's geometry, not navigation state or activity lifecycle. */
internal class MainNavigationChrome(private val binding: ActivityMainBinding) {
    private val toolbar = binding.toolbarLayout
    private val defaultToolbarHeight = toolbar.toolbar.layoutParams.height
    private val defaultFragmentTopMargin = (binding.fragmentHolder.layoutParams as ViewGroup.MarginLayoutParams).topMargin
    private val defaultRailWidth = binding.mainNavigationRail.layoutParams.width

    val railWidth: Int
        get() = binding.mainNavigationRail.layoutParams.width.takeIf { it > 0 } ?: defaultRailWidth

    fun apply(compact: Boolean) {
        val resources = binding.root.resources
        val toolbarHeight = if (compact) resources.getDimensionPixelSize(R.dimen.main_compact_toolbar_height) else defaultToolbarHeight
        val navigationRailWidth = if (compact) resources.getDimensionPixelSize(R.dimen.main_compact_navigation_rail_width) else defaultRailWidth

        setHeight(toolbar.toolbar, toolbarHeight)
        toolbar.toolbar.minimumHeight = toolbarHeight
        setHeight(toolbar.toolbarSearchContainer.root, toolbarHeight)
        setHeight(toolbar.toolbarContextualSearchContainer.root, toolbarHeight)

        val privacyStatusHeight = if (toolbar.incognitoStatus.visibility == View.VISIBLE) toolbar.incognitoStatus.height else 0
        val normalToolbarHeight = when {
            toolbar.toolbar.visibility == View.GONE -> 0
            compact -> toolbarHeight
            else -> defaultFragmentTopMargin
        }
        val topMargin = normalToolbarHeight + privacyStatusHeight
        val fragmentParams = binding.fragmentHolder.layoutParams as ViewGroup.MarginLayoutParams
        if (fragmentParams.topMargin != topMargin) {
            fragmentParams.topMargin = topMargin
            binding.fragmentHolder.layoutParams = fragmentParams
        }
        val railParams = binding.mainNavigationRail.layoutParams
        if (railParams.width != navigationRailWidth) {
            railParams.width = navigationRailWidth
            binding.mainNavigationRail.layoutParams = railParams
        }
    }

    fun applySearchInsets(navigationRail: Boolean) {
        val start = if (navigationRail) railWidth else 0
        val bottom = if (navigationRail) 0 else MainNavigationGeometry.occupiedBottomHeight(binding.mainBottomNavigation)
        setSearchInsets(start, bottom)
    }

    fun resetSearchInsets() = setSearchInsets(0, 0)

    private fun setSearchInsets(start: Int, bottom: Int) {
        setStartMargin(binding.fragmentHolder, start)
        setStartMargin(toolbar.root, start)
        val view = binding.fragmentHolder
        val params = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (params.bottomMargin != bottom) {
            params.bottomMargin = bottom
            view.layoutParams = params
        }
    }

    private fun setStartMargin(view: View, margin: Int) {
        val params = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (params.marginStart != margin) {
            params.marginStart = margin
            view.layoutParams = params
        }
    }

    private fun setHeight(view: View, height: Int) {
        val params = view.layoutParams
        if (params.height != height) {
            params.height = height
            view.layoutParams = params
        }
    }
}
