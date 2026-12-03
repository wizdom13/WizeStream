/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.playlist

import android.view.View
import androidx.core.view.children
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.player.playqueue.PlayQueueItem

object LocalDownloadLikes {
    @JvmStatic
    fun bind(binding: FragmentVideoDetailBinding, item: PlayQueueItem) {
        binding.detailViewCountView.visibility = View.GONE
        val row = binding.detailLikesRow
        if (row != null) {
            row.visibility = View.VISIBLE
            row.children.filter { it !== binding.detailLocalLikes }.forEach { it.visibility = View.GONE }
        }
        // Wide landscape layouts host the local heart outside the public statistics panel.
        binding.detailLocalLikes.bindLocal(item, if (row != null) binding.detailsPanel else null)
    }
}
