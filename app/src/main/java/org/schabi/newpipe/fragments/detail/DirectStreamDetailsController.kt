/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.DirectStreamDetailsBinding
import org.schabi.newpipe.local.radio.RadioStationFinder
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.helper.SleepTimerDialog
import org.schabi.newpipe.player.pip.NativePipController
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor
import org.schabi.newpipe.player.playqueue.DirectStreamFavorites
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.external_communication.ShareUtils

/** A view-owned direct-stream page; opening it never replaces the active audio player. */
class DirectStreamDetailsController(
    private val activity: AppCompatActivity,
    private val binding: DirectStreamDetailsBinding,
    private val onPlay: Runnable,
    private val onBackground: Runnable,
    private val onPopup: Runnable,
    private val onVideo: Runnable
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var item: PlayQueueItem? = null
    private var player: Player? = null
    private var visible = true
    private var favorite: Boolean? = null
    private var favoriteJob: Job? = null
    private var generation = 0
    private var informationDialog: AlertDialog? = null
    private var radioVolumeDialog: RadioVolumeDialog? = null

    init {
        binding.directStreamPlayPause.setOnClickListener {
            if (inCurrentProfile()) {
                activePlayer()?.playPause() ?: onPlay.run()
                render()
            }
        }
        binding.directStreamPrevious.setOnClickListener { navigate(-1) }
        binding.directStreamNext.setOnClickListener { navigate(1) }
        binding.directStreamFavorite.setOnClickListener { toggleFavorite() }
        binding.directStreamSleepTimer.setOnClickListener { activePlayer()?.let { SleepTimerDialog.show(activity, it) } }
        binding.directStreamInformation.setOnClickListener { showInformation() }
        binding.directStreamAudioPlayer.setOnClickListener {
            if (activePlayer() != null) NavigationHelper.openPlayQueue(activity)
        }
        binding.directStreamBackground.setOnClickListener { if (inCurrentProfile()) onBackground.run() }
        binding.directStreamPopup.setOnClickListener { if (inCurrentProfile()) onPopup.run() }
        binding.directStreamWatch.setOnClickListener { if (inCurrentProfile()) onVideo.run() }
        binding.directStreamPip.setOnClickListener {
            if (activePlayer() != null && !NativePipController(activity).enterPictureInPicture()) {
                Toast.makeText(activity, R.string.direct_stream_pip_unavailable, Toast.LENGTH_SHORT).show()
            }
        }
        binding.directStreamCopyId.setOnClickListener {
            item?.directStreamDescriptor?.channelId?.takeIf { it.isNotBlank() && inCurrentProfile() }
                ?.let { ShareUtils.copyToClipboard(activity, it) }
        }
        binding.directStreamCopyDetails.setOnClickListener {
            item?.takeIf { inCurrentProfile() }?.let {
                ShareUtils.copyToClipboard(activity, "${it.title}\n${binding.directStreamSummary.text}")
            }
        }
        binding.radioFindStation.setOnClickListener {
            if (!visible) return@setOnClickListener
            val active = activePlayer() ?: return@setOnClickListener
            if (active.service.player === active) {
                active.playQueue?.item?.let { RadioStationFinder.open(activity, it) }
            }
        }
    }

    fun bind(value: PlayQueueItem?, activePlayer: Player?) {
        val next = value?.takeIf { it.isRadio || it.isLiveTv }
        val changed = item !== next
        if (changed || player !== activePlayer) dismissDialogs()
        player = activePlayer
        if (changed) {
            item = next
            generation++
            favoriteJob?.cancel()
            favorite = null
            next?.let {
                binding.directStreamSummary.text = summary(it)
                binding.directStreamCopyId.isVisible = it.isLiveTv && !it.directStreamDescriptor?.channelId.isNullOrBlank()
                refreshFavorite()
            }
        }
        render()
    }

    fun refresh() {
        refreshFavorite()
        render()
    }

    fun setVisible(value: Boolean) {
        visible = value
        if (!value) dismissDialogs()
        render()
    }

    fun dismissInformation() {
        informationDialog?.dismiss()
        informationDialog = null
    }

    fun dismissDialogs() {
        dismissInformation()
        radioVolumeDialog?.close()
        radioVolumeDialog = null
    }

    fun showRadioVolume() {
        val station = item?.takeIf { it.isRadio && visible && inCurrentProfile() } ?: return
        if (radioVolumeDialog?.isShowing == true) return
        val active = activePlayer()
        if (active == null) {
            Toast.makeText(activity, R.string.radio_volume_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val profile = ProfileManager.getActiveProfileId(activity)
        val dialog = RadioVolumeDialog(activity, active) {
            visible && item === station && ProfileManager.getActiveProfileId(activity) == profile && activePlayer() === active
        }
        if (dialog.show()) {
            radioVolumeDialog = dialog
        } else {
            Toast.makeText(activity, R.string.radio_volume_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    fun close() {
        dismissDialogs()
        scope.cancel()
        item = null
        player = null
        binding.root.isVisible = false
    }

    private fun inCurrentProfile(): Boolean {
        val current = item ?: return false
        return current.directStreamDescriptor?.profileId?.let { it == ProfileManager.getActiveProfileId(activity) } != false
    }

    private fun activePlayer(): Player? {
        val current = item ?: return null
        if (!inCurrentProfile()) return null
        val profile = ProfileManager.getActiveProfileId(activity)
        fun matches(activeItem: PlayQueueItem?): Boolean {
            return activeItem?.isSameItem(current) == true && activeItem.directStreamDescriptor?.profileId?.let { it == profile } != false
        }
        return player?.takeIf {
            !it.exoPlayerIsNull() && matches(it.playQueue?.item) && matches(it.currentItem)
        }
    }

    private fun render() {
        val current = item
        binding.root.isVisible = current != null && visible
        if (current == null) return
        val active = activePlayer()
        if (active == null) dismissDialogs()
        val allowed = inCurrentProfile()
        val queue = active?.playQueue
        binding.directStreamPrevious.setText(if (current.isRadio) R.string.direct_stream_previous_station else R.string.direct_stream_previous_channel)
        binding.directStreamNext.setText(if (current.isRadio) R.string.direct_stream_next_station else R.string.direct_stream_next_channel)
        binding.directStreamPrevious.isEnabled = queue != null && queue.index > 0
        binding.directStreamNext.isEnabled = queue != null && queue.index + 1 < queue.size()
        val playing = active?.playWhenReady == true
        binding.directStreamPlayPause.setText(if (playing) R.string.pause else R.string.play)
        binding.directStreamPlayPause.setIconResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow)
        binding.directStreamPlayPause.isEnabled = allowed
        binding.directStreamSleepTimer.isEnabled = active != null
        binding.directStreamSleepTimer.isActivated = active?.isSleepTimerActive == true
        binding.directStreamInformation.isEnabled = active != null
        binding.directStreamAudioPlayer.isEnabled = active != null
        binding.directStreamTvModes.isVisible = current.isLiveTv
        binding.directStreamWatch.isEnabled = allowed && (active == null || !active.videoPlayerSelected() || active.isAudioOnly)
        binding.directStreamBackground.isEnabled = allowed && (active == null || !active.audioPlayerSelected())
        binding.directStreamPopup.isEnabled = allowed && (active == null || !active.popupPlayerSelected())
        binding.directStreamPip.isVisible = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        binding.directStreamPip.isEnabled = active != null && active.videoPlayerSelected() && !active.isAudioOnly
        binding.directStreamFavorite.isVisible = current.directStreamDescriptor != null
        binding.directStreamFavorite.isEnabled = allowed && favorite != null && favoriteJob?.isActive != true
        binding.directStreamFavorite.isActivated = favorite == true
        binding.directStreamFavorite.setIconResource(if (favorite == true) R.drawable.ic_favorite else R.drawable.ic_favorite_outline)
        binding.directStreamFavorite.setText(
            if (current.isRadio) {
                if (favorite == true) R.string.radio_remove_saved else R.string.radio_save_station
            } else {
                if (favorite == true) R.string.tv_remove_favorite else R.string.tv_save_favorite
            }
        )
        binding.directStreamCopyDetails.isEnabled = allowed
        binding.directStreamCopyId.isEnabled = allowed
        binding.radioFindStation.isVisible = current.isRadio
        binding.radioFindStation.isEnabled = allowed && active != null
    }

    private fun navigate(offset: Int) {
        val active = activePlayer() ?: return
        val queue = active.playQueue ?: return
        val target = queue.getItem(queue.index + offset) ?: return
        // An explicit station/channel action must not restart the current stream after five seconds.
        active.selectQueueItem(target)
    }

    private fun refreshFavorite() {
        val current = item ?: return
        if (favoriteJob?.isActive == true || !inCurrentProfile()) return
        val token = generation
        favoriteJob = scope.launch {
            try {
                val saved = DirectStreamFavorites.isFavorite(activity, current)
                if (token == generation && inCurrentProfile()) favorite = saved
            } catch (_: IOException) {
                if (token == generation) favorite = null
            } finally {
                if (token == generation) {
                    favoriteJob = null
                    render()
                }
            }
        }
    }

    private fun toggleFavorite() {
        val current = item ?: return
        val saved = favorite ?: return
        if (favoriteJob?.isActive == true || !inCurrentProfile()) return
        val token = generation
        favoriteJob = scope.launch {
            try {
                val success = DirectStreamFavorites.setFavorite(activity, current, !saved)
                if (token == generation && inCurrentProfile()) {
                    if (success) favorite = !saved else showFavoriteError()
                }
            } catch (_: IOException) {
                if (token == generation && inCurrentProfile()) showFavoriteError()
            } finally {
                if (token == generation) {
                    favoriteJob = null
                    render()
                }
            }
        }
        render()
    }

    private fun showFavoriteError() {
        Toast.makeText(activity, R.string.direct_stream_favorite_failed, Toast.LENGTH_LONG).show()
    }

    private fun summary(current: PlayQueueItem): String {
        val descriptor = current.directStreamDescriptor
        val rows = mutableListOf<String>()
        if (descriptor == null || listOf(descriptor.country, descriptor.language, descriptor.genres).all(String::isBlank)) {
            current.uploader.takeIf(String::isNotBlank)?.let(rows::add)
        }
        fun row(label: Int, value: String?) {
            value?.takeIf(String::isNotBlank)?.let { rows += activity.getString(R.string.direct_stream_detail_value, activity.getString(label), it) }
        }
        row(R.string.radio_country, descriptor?.country)
        row(R.string.radio_language, descriptor?.language)
        row(R.string.radio_genre, descriptor?.genres)
        val source = descriptor?.sourceName?.takeIf(String::isNotBlank) ?: activity.getString(
            if (descriptor?.source == DirectStreamDescriptor.Source.CUSTOM) R.string.direct_stream_custom_source else R.string.direct_stream_unknown_source
        )
        rows += activity.getString(R.string.direct_stream_source, source)
        descriptor?.channelId?.takeIf { current.isLiveTv && it.isNotBlank() }?.let {
            rows += activity.getString(
                if (descriptor.source == DirectStreamDescriptor.Source.IPTV_ORG) R.string.direct_stream_iptv_channel_id else R.string.direct_stream_channel_id,
                it
            )
        }
        return rows.joinToString("\n")
    }

    private fun showInformation() {
        val active = activePlayer() ?: return
        if (informationDialog?.isShowing == true) return
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.playback_information)
            .setMessage(active.playbackInformation.text(activity))
            .setPositiveButton(R.string.ok, null)
            .create()
        val handler = Handler(Looper.getMainLooper())
        val refresh = object : Runnable {
            override fun run() {
                if (!dialog.isShowing || activePlayer() !== active) return
                dialog.findViewById<TextView>(android.R.id.message)?.text = active.playbackInformation.text(activity)
                handler.postDelayed(this, 1000)
            }
        }
        dialog.setOnDismissListener {
            handler.removeCallbacks(refresh)
            if (informationDialog === dialog) informationDialog = null
        }
        informationDialog = dialog
        dialog.show()
        dialog.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
        handler.postDelayed(refresh, 1000)
    }
}
