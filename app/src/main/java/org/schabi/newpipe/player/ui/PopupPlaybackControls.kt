/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.util.Log
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AlertDialog
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.PlayerBinding
import org.schabi.newpipe.player.PlaybackPresentationMode
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.boost.VolumeBoostDialog
import org.schabi.newpipe.player.helper.PlaybackParameterDialog
import org.schabi.newpipe.themes.ThemePlayerView
import org.schabi.newpipe.util.NavigationHelper

/** Dialogs belong to the attached overlay, not an activity that may be absent. */
class PopupPlaybackControls(private val binding: PlayerBinding, private val player: Player) {
    private var dialog: AlertDialog? = null
    private val context get() = binding.root.context

    fun bind() {
        binding.popupBackgroundButton.setOnClickListener {
            NavigationHelper.switchToBackgroundPlayer(context, player)
        }
        binding.listenModeButton.setOnClickListener {
            val listening = player.playbackPresentationMode == PlaybackPresentationMode.LISTEN_VISUALIZER
            player.setPlaybackPresentationMode(
                if (listening) PlaybackPresentationMode.VIDEO else PlaybackPresentationMode.LISTEN_VISUALIZER
            )
        }
        binding.volumeBoostButton.setOnClickListener {
            show { VolumeBoostDialog.create(context, player) }
        }
    }

    fun refresh() {
        binding.popupBackgroundButton.visibility = View.VISIBLE
        PortraitPlayerActions.apply(binding.secondaryControls)
        binding.listenModeButton.visibility = View.VISIBLE
        binding.volumeBoostButton.visibility = View.VISIBLE
        binding.audioVisualizer.setAudioProcessor(player.visualizerAudioProcessor)
        updatePresentation(player.playbackPresentationMode)
        updateVolumeBoost(player.volumeBoostGainMb, player.isVolumeBoostOperational)
    }

    fun updatePresentation(mode: PlaybackPresentationMode) {
        val listening = mode == PlaybackPresentationMode.LISTEN_VISUALIZER
        binding.listenModeButton.setListening(listening)
        ThemePlayerView.updatePresentation(binding, listening)
        if (listening) binding.endScreen.visibility = View.GONE
    }

    fun updateVolumeBoost(gainMb: Int, operational: Boolean) {
        binding.volumeBoostButton.isActivated = gainMb > 0
        binding.volumeBoostButton.alpha = if (gainMb > 0 && operational) 1f else 0.7f
        binding.volumeBoostButton.contentDescription = if (gainMb > 0) {
            context.getString(R.string.volume_boost_active, gainMb / 100)
        } else {
            context.getString(R.string.volume_boost)
        }
    }

    fun showSpeedDialog() {
        show {
            PlaybackParameterDialog.createForPopup(
                context,
                player.playbackSpeed.toDouble(),
                player.playbackPitch.toDouble(),
                player.playbackSkipSilence,
                player.playbackSkipSilenceAvailable,
                player::setPlaybackParameters
            )
        }
    }

    private fun show(create: () -> AlertDialog) {
        if (!binding.root.isAttachedToWindow) return
        dismissDialog()
        try {
            val next = create()
            next.window?.setType(PopupPlayerUi.popupLayoutParamType())
            next.setOnDismissListener { if (dialog === next) dialog = null }
            dialog = next
            next.show()
        } catch (e: WindowManager.BadTokenException) {
            dialog = null
            Log.w("PopupPlaybackControls", "Popup window no longer available", e)
        } catch (e: SecurityException) {
            dialog = null
            Log.w("PopupPlaybackControls", "Popup permission no longer available", e)
        }
    }

    fun dismissDialog() {
        dialog?.dismiss()
        dialog = null
    }

    fun close() {
        dismissDialog()
        binding.popupBackgroundButton.setOnClickListener(null)
        binding.popupBackgroundButton.visibility = View.GONE
        binding.listenModeButton.setOnClickListener(null)
        binding.volumeBoostButton.setOnClickListener(null)
        binding.audioVisualizer.setAudioProcessor(null)
    }
}
