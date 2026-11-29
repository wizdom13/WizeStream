/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.ui

import android.view.View
import android.widget.TextView
import org.schabi.newpipe.databinding.PlayerBinding
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.PlaybackPresentationMode
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.util.StreamTypeUtil

/** Direct audio livestreams have no video surface, including when metadata has no StreamInfo. */
internal object DirectMediaPresentation {
    @JvmStatic
    fun updateStreamViews(binding: PlayerBinding, player: Player): Boolean {
        val tag = player.currentMetadata as? LocalMediaItemTag ?: return false
        updateLiveControls(binding.playbackLiveSync, binding.playbackEndTime, tag.streamType)
        update(binding.surfaceView, binding.endScreen, tag.streamType, player.playbackPresentationMode)
        updateQuality(binding.qualityTextView, player)
        binding.audioTrackTextView.visibility = View.GONE
        binding.playbackSpeed.visibility = View.VISIBLE
        return true
    }

    @JvmStatic
    fun updateQuality(label: TextView, player: Player): Boolean {
        if (!player.playbackPresentationMode.rendersVideo()) {
            label.visibility = View.GONE
            return true
        }
        if (player.currentMetadata !is LocalMediaItemTag) return false
        val quality = player.liveQualityController
        label.visibility = if (quality.hasSelectableOptions()) View.VISIBLE else View.GONE
        if (quality.isLivePlayback) label.text = quality.currentLabel
        return true
    }

    @JvmStatic
    fun updateLiveControls(live: View, endTime: View, type: StreamType) {
        val isLive = StreamTypeUtil.isLiveStream(type)
        live.visibility = if (isLive) View.VISIBLE else View.GONE
        endTime.visibility = if (isLive) View.GONE else View.VISIBLE
    }

    @JvmStatic
    fun update(surface: View, artwork: View, type: StreamType, mode: PlaybackPresentationMode) {
        val showVideo = !StreamTypeUtil.isAudio(type) && mode.rendersVideo()
        surface.visibility = if (showVideo) View.VISIBLE else View.GONE
        artwork.visibility = if (!showVideo && !mode.allowsVisualizer()) View.VISIBLE else View.GONE
    }
}
