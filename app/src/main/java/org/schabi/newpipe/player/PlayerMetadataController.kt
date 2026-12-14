/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import android.content.Context
import android.graphics.Bitmap
import androidx.media3.common.C
import androidx.media3.common.Player as Media3Player
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.Optional
import org.schabi.newpipe.R
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.error.UserAction
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.player.autoplay.AutoplayCandidates
import org.schabi.newpipe.player.autoplay.AutoplayHistory
import org.schabi.newpipe.player.autoplay.AutoplayReason
import org.schabi.newpipe.player.autoplay.AutoplaySettings
import org.schabi.newpipe.player.autoplay.MusicAutoplayPolicy
import org.schabi.newpipe.player.autoplay.PersonalizedAutoplay
import org.schabi.newpipe.player.helper.PlayerHelper
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.recommendations.RecommendationWorkDispatcher
import org.schabi.newpipe.util.ContentBlockingHelper

/** Owns current media metadata and the work triggered when it changes. */
internal class PlayerMetadataController(
    private val player: Player,
    private val context: Context,
    private val historyController: PlayerHistoryController,
    private val playbackParametersController: PlaybackParametersController,
    private val sponsorBlockController: SponsorBlockPlaybackController,
    private val thumbnailController: PlayerThumbnailController,
    private val localMetadataController: PlayerLocalMetadataController,
    private val offlineRequest: OfflineSponsorBlockRequest = OfflineSponsorBlockRequest.create(context)
) {
    var currentMetadata: MediaItemTag? = null
        private set

    private var autoplayRanking: Disposable? = null
    private var offlineEngine: Media3Player? = null
    private var offlineTag: LocalMediaItemTag? = null

    fun onEvents(media3Player: Media3Player) {
        if (player.getExoPlayer() !== media3Player) return
        val metadata = MediaItemTag.from(media3Player.currentMediaItem)
        if (!metadata.isPresent) {
            cancelOfflineSponsorBlock()
            return
        }
        metadata.ifPresent { tag ->
            if (tag === currentMetadata) {
                // A rebuilt engine can reuse the same tag, but must own a new request.
                if (tag is LocalMediaItemTag && tag.item.isLocalMedia) {
                    loadOfflineSponsorBlock(media3Player, tag)
                }
                return@ifPresent
            }
            cancelOfflineSponsorBlock()
            val previousInfo = currentMetadata?.maybeStreamInfo?.orElse(null)
            val previousAudioTrack = currentMetadata?.maybeAudioTrack?.orElse(null)
            currentMetadata = tag
            val newInfo = tag.maybeStreamInfo.orElse(null)
            if (previousInfo?.url != newInfo?.url || previousInfo?.serviceId != newInfo?.serviceId) cancelAutoplayRanking()

            if (tag is org.schabi.newpipe.player.mediaitem.ExceptionTag) {
                player.autoplaySession.onFailedTag(tag)
            }
            if (tag.errors.isNotEmpty()) {
                ErrorUtil.createNotification(
                    context,
                    ErrorInfo(
                        tag.errors,
                        UserAction.PLAY_STREAM,
                        "Loading failed for [${tag.title}]: ${tag.streamUrl}",
                        tag.serviceId,
                        tag.streamUrl
                    )
                )
            }

            tag.maybeStreamInfo.ifPresent { info ->
                player.onChannelPlaybackMetadata(info)
                if (Player.DEBUG) {
                    android.util.Log.d(
                        Player.TAG,
                        "ExoPlayer - onEvents() update stream info: ${info.name}"
                    )
                }
                if (previousInfo == null || previousInfo.url != info.url) {
                    updateMetadataWith(info)
                } else if (previousAudioTrack == null ||
                    tag.maybeAudioTrack
                        .map {
                            it.selectedAudioStreamIndex !=
                                previousAudioTrack.selectedAudioStreamIndex
                        }
                        .orElse(false)
                ) {
                    player.notifyAudioTrackUpdateToListeners()
                }
            }
            if (tag is LocalMediaItemTag) {
                if (tag.item.isRadio || tag.item.isLiveTv) {
                    if (tag.item.isLiveTv) player.liveQualityController.onItemLoaded()
                    localMetadataController.cancel()
                    sponsorBlockController.updateSegments(emptyList())
                    if (tag.item.isRadio) {
                        thumbnailController.loadRadio(
                            player.radioNowPlayingController.currentSnapshot()
                                ?: org.schabi.newpipe.player.radio.RadioNowPlaying(tag.item, null)
                        )
                    } else {
                        thumbnailController.load(emptyList())
                    }
                    player.notifyMetadataUpdateToListeners()
                    player.UIs().call { ui -> ui.onMetadataChanged(player.presentationMetadata ?: tag) }
                } else {
                    loadOfflineSponsorBlock(media3Player, tag)
                    updateMetadataForLocalMedia(tag.item)
                }
            }
        }
    }

    fun clear() {
        cancelAutoplayRanking()
        cancelOfflineSponsorBlock()
        currentMetadata = null
    }

    private fun loadOfflineSponsorBlock(engine: Media3Player, tag: LocalMediaItemTag) {
        if (offlineEngine === engine && offlineTag === tag) return
        cancelOfflineSponsorBlock()
        // Retire the previous item's markers before scheduling any provider access.
        sponsorBlockController.updateSegments(emptyList())
        offlineEngine = engine
        offlineTag = tag
        offlineRequest.load(
            tag.item.url,
            {
                player.getExoPlayer() === engine &&
                    currentMetadata === tag &&
                    MediaItemTag.from(engine.currentMediaItem).orElse(null) === tag
            },
            sponsorBlockController::updateSegments
        )
    }

    fun cancelOfflineSponsorBlock() {
        val hadOfflineItem = offlineEngine != null
        offlineEngine = null
        offlineTag = null
        offlineRequest.cancel()
        if (hadOfflineItem) sponsorBlockController.updateSegments(emptyList())
    }

    fun currentStreamInfo(): Optional<StreamInfo> = Optional.ofNullable(currentMetadata)
        .flatMap(MediaItemTag::getMaybeStreamInfo)

    fun updateMetadataWith(info: StreamInfo) {
        if (Player.DEBUG) {
            android.util.Log.d(
                Player.TAG,
                "Playback - onMetadataChanged() called, playing: ${info.name}"
            )
        }
        if (player.exoPlayerIsNull()) return

        player.liveQualityController.onItemLoaded()
        localMetadataController.cancel()
        cancelOfflineSponsorBlock()
        playbackParametersController.applySpeedProfile(info)
        sponsorBlockController.updateSegments(info)
        maybeAutoQueueNextStream(info)
        thumbnailController.load(info)
        // The recommendation model is serialized to preferences; do not perform that work
        // on the playback event thread when a new video's metadata arrives.
        if (!player.isPlaybackHistoryPrivate()) {
            RecommendationWorkDispatcher.observe(context, info.relatedItems.orEmpty())
        }
        historyController.registerViewed()

        player.notifyMetadataUpdateToListeners()
        player.notifyAudioTrackUpdateToListeners()
        player.UIs().call { ui -> ui.onMetadataChanged(info) }
    }

    fun updateMetadataForLocalMedia(
        item: org.schabi.newpipe.player.playqueue.PlayQueueItem
    ) {
        player.liveQualityController.onItemLoaded()
        thumbnailController.loadLocal(item)
        localMetadataController.load(item)
        historyController.registerViewed(item)
        player.notifyMetadataUpdateToListeners()
        player.notifyAudioTrackUpdateToListeners()
        val metadata = checkNotNull(currentMetadata)
        player.UIs().call { ui -> ui.onMetadataChanged(metadata) }
    }

    fun videoUrl(): String = currentMetadata?.streamUrl
        ?: context.getString(R.string.unknown_content)

    fun videoUrlAtCurrentTime(): String {
        val item = player.currentItem ?: return videoUrl()
        return CurrentPlaybackShare.timestampedUrlForItem(player, item) ?: item.url
    }

    fun videoTitle(): String = currentMetadata?.title
        ?: context.getString(R.string.unknown_content)

    fun uploaderName(): String = currentMetadata?.uploaderName
        ?: context.getString(R.string.unknown_content)

    fun thumbnail(): Bitmap? = thumbnailController.getCurrentThumbnail()

    fun selectedVideoStream(): Optional<VideoStream> {
        val quality = currentMetadata?.maybeQuality?.orElse(null) ?: return Optional.empty()
        if (!quality.isAdaptive) {
            return Optional.ofNullable(
                quality.sortedVideoStreams.getOrNull(quality.selectedVideoStreamIndex)
            )
        }

        val selectedFormatId = player.getExoPlayer()?.currentTracks?.groups
            ?.asSequence()
            ?.filter { group -> group.type == C.TRACK_TYPE_VIDEO && group.isSelected }
            ?.flatMap { group ->
                (0 until group.length).asSequence()
                    .filter(group::isTrackSelected)
                    .map { index -> group.mediaTrackGroup.getFormat(index).id }
            }
            ?.firstOrNull { id -> !id.isNullOrBlank() }

        return Optional.ofNullable(
            quality.sortedVideoStreams.firstOrNull { stream ->
                stream.itag.toString() == selectedFormatId
            }
        )
    }

    fun selectedAudioStream(): Optional<AudioStream> = Optional.ofNullable(currentMetadata)
        .flatMap(MediaItemTag::getMaybeAudioTrack)
        .map(MediaItemTag.AudioTrack::getSelectedAudioStream)

    private fun cancelAutoplayRanking() {
        autoplayRanking?.dispose()
        autoplayRanking = null
    }

    private fun maybeAutoQueueNextStream(info: StreamInfo) {
        val playQueue = player.playQueue ?: return
        if (playQueue.index != playQueue.size() - 1 ||
            player.repeatMode != Media3Player.REPEAT_MODE_OFF ||
            !PlayerHelper.isAutoQueueEnabled(context)
        ) {
            return
        }
        val currentQueueItem = playQueue.item
        val preferShortFormContent =
            info.isShortFormContent || currentQueueItem?.isShortFormContent == true
        if (!player.autoplaySession.owns(playQueue)) return
        val rules = ContentBlockingHelper.getRules(context, ContentBlockingHelper.Target.RELATED_ITEMS)
        val settings = AutoplaySettings.read(context)
        val ranked = AutoplayCandidates.rankConfigured(
            info,
            info.relatedItems.orEmpty().filterNot(rules::isBlocked),
            playQueue.streams,
            preferShortFormContent,
            settings
        ).filter { player.autoplaySession.candidateAllowed(it.serviceId, it.url, settings) }
        val engine = player.getExoPlayer() ?: return
        val item = currentQueueItem ?: return
        val publicSession = !player.isPlaybackHistoryPrivate()
        val admission = if (publicSession && settings.permitsPersonalization()) {
            PersonalizedAutoplay.capture(context, info.serviceId, info.url)
        } else {
            null
        }
        val reason = AutoplayReason.select(settings, admission != null, MusicAutoplayPolicy.isMusicSource(info))
        val history = if (publicSession && settings.avoidWatched) AutoplayHistory.capture(context) else null
        if (admission == null && history == null) {
            player.autoplaySession.offer(playQueue, ranked.take(3).map(::PlayQueueItem), reason)
            return
        }
        cancelAutoplayRanking()
        autoplayRanking = Single.fromCallable {
            val candidates = if (history != null) AutoplayHistory.exclude(context, history, info.serviceId, ranked) else ranked
            if (admission != null) PersonalizedAutoplay.rank(context, admission, candidates, settings.avoidWatched) else candidates
        }.subscribeOn(Schedulers.io()).observeOn(AndroidSchedulers.mainThread()).subscribe({ candidates ->
            if (player.getExoPlayer() === engine && player.autoplaySession.owns(playQueue) &&
                playQueue.item === item && currentMetadata?.streamUrl == info.url && !player.isPlaybackHistoryPrivate() &&
                (admission == null || admission.current(context)) && (history == null || history.current(context)) &&
                AutoplaySettings.read(context) == settings
            ) {
                player.autoplaySession.offer(playQueue, candidates.take(3).map(::PlayQueueItem), reason)
            }
        }, { /* Do not fall back to potentially excluded items on model failure. */ })
    }
}
