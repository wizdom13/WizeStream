/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.views.FloatingBottomNavigationView

/** View-only inset handling. The fragment retains fullscreen and view-lifecycle ownership. */
internal object DetailLayoutInsets {
    @JvmStatic
    fun topMargin(fullscreen: Boolean, inset: Int): Int = if (fullscreen) 0 else inset.coerceAtLeast(0)

    @JvmStatic
    fun bottomInset(fullscreen: Boolean, wideDetailLayout: Boolean, navigation: Int, cutout: Int): Int = if (fullscreen || wideDetailLayout) 0 else maxOf(navigation, cutout, 0)

    @JvmStatic
    fun applyBottom(
        binding: FragmentVideoDetailBinding,
        navigation: View,
        navigationBase: Int,
        pagerBase: Int,
        fullscreen: Boolean
    ) {
        val insets = ViewCompat.getRootWindowInsets(binding.root)
        val bottom = bottomInset(
            fullscreen,
            binding.relatedItemsLayout != null,
            insets?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0,
            insets?.getInsets(WindowInsetsCompat.Type.displayCutout())?.bottom ?: 0
        )
        val floating = navigation as? FloatingBottomNavigationView
        val gap = if (fullscreen) 0 else floating?.floatingBottomSpacing ?: 0
        if (floating != null) {
            floating.applySystemInsets(0, 0, 0, navigationBase, Insets.of(0, 0, 0, bottom))
        } else {
            setBottomMargin(navigation, navigationBase + bottom)
        }
        setBottomMargin(binding.viewPager, pagerBase + bottom + gap)
        setBottomMargin(binding.directStreamDetails.root, bottom)
    }

    internal fun applyBottomMargins(
        navigation: View,
        pager: View,
        directDetails: View,
        navigationBase: Int,
        pagerBase: Int,
        bottom: Int
    ) {
        setBottomMargin(navigation, navigationBase + bottom)
        setBottomMargin(pager, pagerBase + bottom)
        setBottomMargin(directDetails, bottom)
    }

    @JvmStatic
    fun applyTop(binding: FragmentVideoDetailBinding, fullscreen: Boolean, statusBarInset: Int) {
        val view = binding.detailMainContent
        val params = view.layoutParams as ViewGroup.MarginLayoutParams
        val margin = topMargin(fullscreen, statusBarInset)
        if (params.topMargin != margin) {
            params.topMargin = margin
            view.layoutParams = params
        }
    }

    @JvmStatic
    fun applyStart(binding: FragmentVideoDetailBinding?, fullscreen: Boolean, appBarBase: Int, pagerBase: Int) {
        binding ?: return
        setStartMargin(binding.appBarLayout, topMargin(fullscreen, appBarBase))
        setStartMargin(binding.viewPager, topMargin(fullscreen, pagerBase))
        setStartMargin(binding.directStreamDetails.root, topMargin(fullscreen, pagerBase))
    }

    private fun setBottomMargin(view: View, margin: Int) {
        val params = view.layoutParams as ViewGroup.MarginLayoutParams
        if (params.bottomMargin != margin) {
            params.bottomMargin = margin
            view.layoutParams = params
        }
    }

    private fun setStartMargin(view: View, margin: Int) {
        val params = view.layoutParams as ViewGroup.MarginLayoutParams
        if (params.marginStart != margin) {
            params.marginStart = margin
            view.layoutParams = params
        }
    }
}
