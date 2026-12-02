/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import android.view.View
import com.google.android.material.bottomsheet.BottomSheetBehavior
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.util.image.CoilHelper

/** Keep the station header while replacing extractor-only details with direct-stream controls. */
internal object RadioDetailPresentation {
    @JvmStatic
    fun updateArtworkAction(binding: FragmentVideoDetailBinding, item: PlayQueueItem?) {
        binding.detailThumbnailRootLayout.contentDescription = binding.root.context.getString(
            if (item?.isRadio == true) R.string.volume else R.string.play
        )
    }

    @JvmStatic
    fun bindClose(binding: FragmentVideoDetailBinding, dismiss: Runnable) {
        binding.overlayCloseButton.setOnClickListener { dismiss.run() }
        binding.detailRadioCloseButton.setOnClickListener {
            if (it.visibility == View.VISIBLE && it.isEnabled) dismiss.run()
        }
    }

    @JvmStatic
    fun updateClose(binding: FragmentVideoDetailBinding?, radio: Boolean, sheetState: Int) {
        val button = binding?.detailRadioCloseButton ?: return
        val visible = radio && sheetState == BottomSheetBehavior.STATE_EXPANDED
        if (!visible && button.hasFocus()) button.clearFocus()
        button.isEnabled = visible
        button.visibility = if (visible) View.VISIBLE else View.GONE
    }

    @JvmStatic
    fun show(binding: FragmentVideoDetailBinding, station: PlayQueueItem) {
        binding.detailLocalLikes.bind(null)
        binding.detailVideoTitleView.text = station.title
        binding.detailVideoTitleView.maxLines = Int.MAX_VALUE
        binding.detailSubChannelTextView.text = station.uploader
        binding.detailUploaderTextView.text = binding.root.context.getString(R.string.live_radio)
        binding.detailSubChannelTextView.visibility = View.VISIBLE
        binding.detailUploaderTextView.visibility = View.VISIBLE
        binding.detailMetaInfoTextView.text = station.uploader
        binding.detailMetaInfoTextView.visibility = View.GONE
        binding.detailPositionView.visibility = View.GONE
        binding.positionView.visibility = View.GONE
        binding.detailThumbnailPlayButton.visibility = View.GONE
        binding.viewPager.visibility = View.GONE
        binding.root.findViewById<View>(R.id.detail_navigation)?.visibility = View.GONE
        binding.relatedItemsLayout?.visibility = View.GONE
        listOf(
            binding.detailToggleSecondaryControlsView,
            binding.detailSecondaryControlPanel,
            binding.detailSubChannelThumbnailView,
            binding.detailUploaderThumbnailView,
            binding.detailsPanel,
            binding.detailDurationView,
            binding.detailMetaInfoSeparator,
            binding.detailControlsPlaylistAppend,
            binding.detailControlsBackground,
            binding.detailControlsPopup,
            binding.detailControlsDownload,
            binding.detailControlsShare,
            binding.detailControlsOpenInBrowser,
            binding.detailControlsCast,
            binding.detailControlsPlayWithKodi
        ).forEach { it.visibility = View.GONE }
        binding.detailUploaderRootLayout.isClickable = false
        binding.detailThumbnailImageView.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        updateArtworkAction(binding, station)
        CoilHelper.loadRadioLogo(binding.detailThumbnailImageView, station.localThumbnailUrl)
    }
}
