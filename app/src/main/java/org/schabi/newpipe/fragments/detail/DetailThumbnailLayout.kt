/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import org.schabi.newpipe.databinding.FragmentVideoDetailBinding

/** Initializes the Details thumbnail without touching a separately playing popup's surface. */
internal object DetailThumbnailLayout {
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
