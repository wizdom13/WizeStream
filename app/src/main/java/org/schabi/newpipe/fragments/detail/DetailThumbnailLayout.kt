/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.view.ViewGroup
import com.google.android.material.appbar.CollapsingToolbarLayout
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding

/** Initializes the Details thumbnail without touching a separately playing popup's surface. */
internal object DetailThumbnailLayout {
    /** Establish phone header spacing before the first measure, independently of player binding. */
    @JvmStatic
    fun ensureInitialLayout(binding: FragmentVideoDetailBinding?): Int {
        binding ?: return 0
        val thumbnail = binding.detailThumbnailImageView
        val height = thumbnail.layoutParams.height.takeIf { it > 0 }
            ?: initializeExternalPlayback(binding)
        if (height <= 0) return 0
        val content = binding.detailContentRootLayout
        val margin = content.layoutParams as ViewGroup.MarginLayoutParams
        val top = if (binding.relatedItemsLayout == null) height else 0
        if (margin.topMargin != top) {
            margin.topMargin = top
            content.layoutParams = margin
        }
        return height
    }

    /** A still preview scrolls with its text; only an attached playback view uses parallax. */
    @JvmStatic
    fun updateCollapseParallax(binding: FragmentVideoDetailBinding, playerAttached: Boolean): Boolean {
        val thumbnail = binding.detailThumbnailRootLayout
        val params = thumbnail.layoutParams as CollapsingToolbarLayout.LayoutParams
        val multiplier = if (playerAttached) 0.5f else 0f
        if (params.parallaxMultiplier == multiplier) return false
        params.parallaxMultiplier = multiplier
        thumbnail.layoutParams = params
        return true
    }

    @JvmStatic
    fun initializeExternalPlayback(binding: FragmentVideoDetailBinding?): Int {
        val thumbnail = binding?.detailThumbnailImageView ?: return 0
        val metrics = thumbnail.resources.displayMetrics
        val height = if (metrics.heightPixels > metrics.widthPixels) {
            (metrics.widthPixels / (16f / 9f)).toInt()
        } else {
            metrics.heightPixels / 2
        }
        if (height <= 0) return 0
        val params = thumbnail.layoutParams
        if (params.height != height) {
            params.height = height
            thumbnail.layoutParams = params
        }
        thumbnail.minimumHeight = height
        return height
    }
}
