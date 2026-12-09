/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import coil3.Image
import coil3.imageLoader
import coil3.request.Disposable
import coil3.request.allowHardware
import coil3.request.fallback
import coil3.target.Target
import coil3.toBitmap
import coil3.util.CoilUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.concurrent.Future
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.local.radio.RadioStationArtwork
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.radio.RadioArtwork
import org.schabi.newpipe.player.radio.RadioNowPlaying
import org.schabi.newpipe.player.radio.RadioTrack
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.ServiceSearchSupport
import org.schabi.newpipe.util.external_communication.ShareUtils
import org.schabi.newpipe.util.image.CoilHelper
import org.schabi.newpipe.util.image.ImageStrategy

/** View-lifetime radio metadata. Song updates never change the station or start a search. */
class RadioNowPlayingDetails @JvmOverloads constructor(
    private val activity: AppCompatActivity,
    private val owner: LifecycleOwner,
    private val binding: FragmentVideoDetailBinding,
    private val loadSavedArtwork: (Context, PlayQueueItem, (ByteArray?) -> Unit) -> Future<*> = RadioStationArtwork::load
) : DefaultLifecycleObserver {
    private val details = binding.directStreamDetails
    private val preferences = PreferenceManager.getDefaultSharedPreferences(activity)
    private var station: PlayQueueItem? = null
    private var player: Player? = null
    private var profile: String? = null
    private var observation: Job? = null
    private var searchDialog: AlertDialog? = null
    private var shownTrack: RadioTrack? = null
    private var artwork: RadioArtwork? = null
    private var artworkStation: PlayQueueItem? = null
    private var artworkRequest: Disposable? = null
    private var savedArtworkRequest: Future<*>? = null
    private var artworkGeneration = 0
    private var closed = false
    private val profileListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY) {
            owner.lifecycleScope.launch { if (!closed) refreshArtwork() }
        }
    }

    init {
        owner.lifecycle.addObserver(this)
        preferences.registerOnSharedPreferenceChangeListener(profileListener)
        details.radioCopySong.setOnClickListener {
            currentTrack()?.let { ShareUtils.copyToClipboard(activity, it.searchText) }
        }
        details.radioSearchSong.setOnClickListener { showSearch() }
    }

    fun bind(value: PlayQueueItem?, activePlayer: Player?) {
        if (closed) return
        val next = value?.takeIf { it.isRadio }
        if (station === next && player === activePlayer) {
            refresh()
            return
        }
        observation?.cancel()
        dismissSearch()
        cancelArtwork()
        station = next
        player = activePlayer
        profile = next?.let { ProfileManager.getActiveProfileId(activity) }
        showTrack(null)
        if (next == null) return
        render(null)
        if (activePlayer != null) {
            observation = owner.lifecycleScope.launch {
                activePlayer.radioNowPlaying
                    .flowWithLifecycle(owner.lifecycle, Lifecycle.State.STARTED)
                    .collect {
                        // A buffered emission must not update a view that has just stopped.
                        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) render(it)
                    }
            }
        }
    }

    fun refresh() {
        if (!closed && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            render(player?.radioNowPlaying?.value)
        }
    }

    /** The normal station-header preparation may have replaced the image with its logo. */
    fun refreshArtwork() {
        cancelArtwork()
        refresh()
    }

    fun dismissSearch() {
        searchDialog?.dismiss()
        searchDialog = null
    }

    override fun onStop(owner: LifecycleOwner) {
        dismissSearch()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        close()
    }

    fun close() {
        if (closed) return
        closed = true
        observation?.cancel()
        observation = null
        dismissSearch()
        cancelArtwork()
        preferences.unregisterOnSharedPreferenceChangeListener(profileListener)
        owner.lifecycle.removeObserver(this)
        details.radioCopySong.setOnClickListener(null)
        details.radioSearchSong.setOnClickListener(null)
        showTrack(null)
        station = null
        player = null
        profile = null
    }

    private fun inCurrentProfile(): Boolean {
        val selected = station ?: return false
        val current = ProfileManager.getActiveProfileId(activity)
        return profile == current && selected.directStreamDescriptor?.profileId?.let { it == current } != false
    }

    private fun accepted(snapshot: RadioNowPlaying?): RadioTrack? {
        val selected = station ?: return null
        return snapshot?.takeIf {
            it.station === selected && player?.playQueue?.item === selected && inCurrentProfile()
        }?.track?.takeIf { it.title.isNotBlank() }
    }

    private fun currentTrack(): RadioTrack? {
        if (closed || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return null
        return accepted(player?.radioNowPlaying?.value)
    }

    private fun render(snapshot: RadioNowPlaying?) {
        if (closed) return
        val selected = station ?: return
        val track = accepted(snapshot)
        if (shownTrack?.searchText != track?.searchText) dismissSearch()
        showTrack(track)
        binding.overlayTitleTextView.text = track?.title ?: selected.title
        binding.overlayChannelTextView.text = if (track == null) {
            selected.uploader.takeIf(String::isNotBlank) ?: activity.getString(R.string.live_radio)
        } else {
            listOfNotNull(track.artist, selected.title).distinct().joinToString(" · ")
        }
        renderArtwork(selected, track?.artwork)
    }

    private fun showTrack(track: RadioTrack?) {
        shownTrack = track
        details.radioNowPlaying.isVisible = track != null
        details.radioSongTitle.text = track?.title.orEmpty()
        details.radioSongArtist.text = track?.artist.orEmpty()
        details.radioSongArtist.isVisible = !track?.artist.isNullOrBlank()
        details.radioSongAlbum.text = track?.album?.let { activity.getString(R.string.radio_song_album, it) }.orEmpty()
        details.radioSongAlbum.isVisible = !track?.album.isNullOrBlank()
        details.radioCopySong.isEnabled = track != null
        details.radioSearchSong.isEnabled = track != null
    }

    private fun renderArtwork(selected: PlayQueueItem, image: RadioArtwork?) {
        if (artworkStation === selected && artwork == image) return
        cancelArtwork()
        artworkStation = selected
        artwork = image
        CoilUtils.dispose(binding.detailThumbnailImageView)
        CoilUtils.dispose(binding.overlayThumbnail)
        setArtwork(null)
        if (!inCurrentProfile() || !ImageStrategy.shouldLoadImages()) return
        val generation = artworkGeneration
        fun current() = !closed && generation == artworkGeneration && station === selected && inCurrentProfile()
        var requestNumber = 0
        fun request(bytes: ByteArray?, fallback: () -> Unit) {
            if (!current()) return
            val number = ++requestNumber
            val builder = if (bytes == null) {
                CoilHelper.getImageRequest(activity, selected.localThumbnailUrl, R.drawable.ic_radio)
                    .fallback(R.drawable.ic_radio)
            } else {
                RadioStationArtwork.uncached(activity, bytes)
            }
            val disposable = activity.imageLoader.enqueue(
                builder.size(512, 512).allowHardware(false).target(object : Target {
                    override fun onSuccess(result: Image) {
                        if (current() && number == requestNumber) setArtwork(result.toBitmap())
                    }

                    override fun onError(error: Image?) {
                        if (current() && number == requestNumber) fallback()
                    }
                }).build()
            )
            if (current() && number == requestNumber) artworkRequest = disposable else disposable.dispose()
        }
        fun stationLogo() = request(null) { setArtwork(null) }
        fun savedLogo() {
            if (!current()) return
            savedArtworkRequest = loadSavedArtwork(activity, selected) { bytes ->
                if (current()) {
                    if (bytes == null) stationLogo() else request(bytes, ::stationLogo)
                }
            }
        }
        if (image != null) request(image.bytes(), ::savedLogo) else savedLogo()
    }

    private fun setArtwork(bitmap: Bitmap?) {
        listOf(binding.detailThumbnailImageView, binding.overlayThumbnail).forEach {
            if (bitmap == null) it.setImageResource(R.drawable.ic_radio) else it.setImageBitmap(bitmap)
        }
    }

    private fun cancelArtwork() {
        artworkGeneration++
        artworkRequest?.dispose()
        artworkRequest = null
        savedArtworkRequest?.cancel(true)
        savedArtworkRequest = null
        artworkStation = null
        artwork = null
    }

    private fun searchServices(): List<StreamingService> {
        return ServiceHelper.getVisibleProviderServices(activity).filter {
            KidsMode.isSearchAllowed(activity, it.serviceId) &&
                runCatching { ServiceSearchSupport.supportsSearch(it.serviceId) }.getOrDefault(false)
        }
    }

    private fun showSearch() {
        val track = currentTrack() ?: return
        val selected = station
        val services = searchServices()
        if (services.isEmpty()) {
            Toast.makeText(activity, R.string.radio_song_search_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        dismissSearch()
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.radio_song_search_service)
            .setItems(services.map { it.serviceInfo.name }.toTypedArray()) { _, which ->
                val service = services.getOrNull(which) ?: return@setItems
                if (station === selected && currentTrack()?.searchText == track.searchText &&
                    searchServices().any { it === service }
                ) {
                    NavigationHelper.openSearch(activity, service.serviceId, track.searchText)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
        searchDialog = dialog
        dialog.setOnDismissListener { if (searchDialog === dialog) searchDialog = null }
        dialog.show()
    }
}
