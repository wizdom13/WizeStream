/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import android.graphics.Bitmap
import android.util.Log
import coil3.Image
import coil3.imageLoader
import coil3.request.Disposable
import coil3.request.allowHardware
import coil3.target.Target
import coil3.toBitmap
import java.util.concurrent.Future
import org.schabi.newpipe.extractor.Image as ExtractorImage
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.media.LocalMediaThumbnailLoader
import org.schabi.newpipe.local.radio.RadioStationArtwork
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.radio.RadioArtwork
import org.schabi.newpipe.player.radio.RadioNowPlaying
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.StreamTypeUtil
import org.schabi.newpipe.util.image.CoilHelper
import org.schabi.newpipe.util.image.ExtractorImageCompat
import org.schabi.newpipe.util.image.ImageStrategy

/** Owns remote and local thumbnail loading, cancellation, and UI delivery. */
internal class PlayerThumbnailController(private val player: Player) {
    private var currentThumbnail: Bitmap? = null
    private var remoteLoad: Disposable? = null
    private var localLoad: Future<*>? = null
    private var radioStation: PlayQueueItem? = null
    private var radioArtwork: RadioArtwork? = null
    private var savedRadioArtwork: ByteArray? = null
    private var radioProfile: String? = null
    private var loadGeneration = 0L

    fun loadRadio(snapshot: RadioNowPlaying) {
        val owner = ProfileManager.getActiveProfileId(player.context)
        if (radioStation === snapshot.station && radioArtwork == snapshot.track?.artwork && radioProfile == owner) return
        cancel()
        radioStation = snapshot.station
        radioArtwork = snapshot.track?.artwork
        radioProfile = owner
        updateThumbnail(null)
        if (!ImageStrategy.shouldLoadImages() || !RadioStationArtwork.owns(player.context, snapshot.station)) return
        val generation = loadGeneration
        fun current() = generation == loadGeneration &&
            player.playQueue?.item === snapshot.station &&
            owner == ProfileManager.getActiveProfileId(player.context) &&
            RadioStationArtwork.owns(player.context, snapshot.station) && ImageStrategy.shouldLoadImages()
        var requestNumber = 0
        fun request(bytes: ByteArray?, fallback: () -> Unit) {
            if (!current()) return
            val number = ++requestNumber
            val builder = if (bytes == null) {
                CoilHelper.getImageRequest(player.context, snapshot.station.localThumbnailUrl, org.schabi.newpipe.R.drawable.ic_radio, false)
            } else {
                RadioStationArtwork.uncached(player.context, bytes)
            }
            val disposable = player.context.imageLoader.enqueue(
                builder.size(512, 512).allowHardware(false).target(object : Target {
                    override fun onSuccess(result: Image) {
                        if (current() && number == requestNumber) updateThumbnail(result.toBitmap())
                    }

                    override fun onError(error: Image?) {
                        if (current() && number == requestNumber) fallback()
                    }
                }).build()
            )
            if (current() && number == requestNumber) remoteLoad = disposable else disposable.dispose()
        }
        fun stationLogo() = request(null) { updateThumbnail(null) }
        fun savedLogo() {
            if (!current()) return
            localLoad = RadioStationArtwork.load(player.context, snapshot.station) { bytes ->
                if (!current()) return@load
                if (bytes == null) {
                    stationLogo()
                } else {
                    savedRadioArtwork = bytes
                    request(bytes) {
                        savedRadioArtwork = null
                        stationLogo()
                    }
                }
            }
        }
        val embedded = radioArtwork
        if (embedded != null) request(embedded.bytes(), ::savedLogo) else savedLogo()
    }

    fun savedRadioArtworkFor(station: PlayQueueItem?): ByteArray? = savedRadioArtwork?.takeIf {
        station != null && radioStation === station &&
            radioProfile == ProfileManager.getActiveProfileId(player.context) &&
            RadioStationArtwork.owns(player.context, station) && ImageStrategy.shouldLoadImages()
    }

    fun cancelRadio() {
        if (radioStation == null) return
        cancel()
        updateThumbnail(null)
    }

    fun load(info: StreamInfo) {
        val audio = StreamTypeUtil.isAudio(info.streamType)
        // RSS exposes the show's artwork separately from the episode image. Keep its fallback
        // role explicit: a list of thumbnail resolutions is not an ordered artwork fallback.
        val showArtwork = if (audio && info.serviceId == ServiceList.Podcasts.serviceId) {
            ExtractorImageCompat.uploaderAvatarImages(info)
        } else {
            emptyList()
        }
        load(ExtractorImageCompat.thumbnailImages(info), showArtwork, audio)
    }

    fun load(thumbnails: List<ExtractorImage>) = load(thumbnails, emptyList(), false)

    private fun load(thumbnails: List<ExtractorImage>, fallback: List<ExtractorImage>, audio: Boolean) {
        if (Player.DEBUG) {
            Log.d(Player.TAG, "Thumbnail - load() called with thumbnails = [${thumbnails.size}]")
        }
        cancel()
        val placeholder = if (audio) LocalMediaThumbnailLoader.audioPlaceholderBitmap(player.context) else null
        updateThumbnail(placeholder)
        if (!ImageStrategy.shouldLoadImages()) return
        val generation = loadGeneration
        val candidates = listOf(thumbnails, fallback).mapNotNull { images ->
            ImageStrategy.choosePreferredImage(images)?.takeIf(String::isNotBlank)?.let { it to images }
        }.distinctBy { it.first }.map { it.second }
        fun current() = generation == loadGeneration
        var requestNumber = 0
        fun request(index: Int) {
            if (!current()) return
            if (index >= candidates.size || !ImageStrategy.shouldLoadImages()) {
                updateThumbnail(placeholder)
                return
            }
            val number = ++requestNumber
            val disposable = CoilHelper.loadScaledDownThumbnail(
                player.context,
                candidates[index],
                object : Target {
                    override fun onError(error: Image?) {
                        if (current()) request(index + 1)
                    }

                    override fun onSuccess(result: Image) {
                        if (current()) {
                            updateThumbnail(if (ImageStrategy.shouldLoadImages()) result.toBitmap() else placeholder)
                        }
                    }
                }
            )
            // A synchronous error can start the fallback before enqueue returns. Do not replace
            // that newer disposable with the already failed request.
            if (current() && number == requestNumber) remoteLoad = disposable else disposable.dispose()
        }
        request(0)
    }

    fun loadLocal(item: PlayQueueItem) {
        cancel()
        updateThumbnail(null)
        val generation = loadGeneration
        localLoad = LocalMediaThumbnailLoader.loadBitmap(player.context, item) { bitmap ->
            val metadata = player.currentMetadata
            if (generation == loadGeneration && metadata is LocalMediaItemTag && metadata.item.isSameItem(item)) {
                val displayedBitmap =
                    if (bitmap != null || item.streamType != StreamType.AUDIO_STREAM) {
                        bitmap
                    } else {
                        LocalMediaThumbnailLoader.audioPlaceholderBitmap(player.context)
                    }
                updateThumbnail(displayedBitmap)
            }
        }
    }

    fun cancel() {
        loadGeneration++
        radioStation = null
        radioArtwork = null
        savedRadioArtwork = null
        radioProfile = null
        remoteLoad?.dispose()
        remoteLoad = null
        localLoad?.cancel(true)
        localLoad = null
    }

    fun clear() {
        cancel()
        updateThumbnail(null)
    }

    fun getCurrentThumbnail(): Bitmap? = currentThumbnail

    private fun updateThumbnail(bitmap: Bitmap?) {
        if (currentThumbnail !== bitmap) {
            currentThumbnail = bitmap
            player.UIs().call { ui -> ui.onThumbnailLoaded(bitmap) }
        }
    }
}
