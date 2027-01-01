/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW
import androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
import androidx.media3.common.PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED
import androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
import androidx.media3.common.PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE
import androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
import androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
import androidx.media3.common.PlaybackException.ERROR_CODE_IO_NO_PERMISSION
import androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
import androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED
import androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
import androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
import androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED
import androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED
import androidx.media3.common.PlaybackException.ERROR_CODE_TIMEOUT
import androidx.media3.common.PlaybackException.ERROR_CODE_UNSPECIFIED
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import org.schabi.newpipe.R
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.error.UserAction
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousMediaOrigins
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.player.autoplay.AutoplaySession
import org.schabi.newpipe.player.datasource.InvidiousMediaResponse
import org.schabi.newpipe.player.helper.PlayerDataSource
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.resolver.PlaybackResolver
import org.schabi.newpipe.player.resolver.VideoPlaybackResolver
import org.schabi.newpipe.util.InfoCache

/** Owns playback-error classification, recovery scheduling, and user-facing error reporting. */
internal class PlayerErrorController(
    private val player: Player,
    private val eventDispatcher: PlayerEventDispatcher,
    private val videoResolver: VideoPlaybackResolver,
    private val networkDiagnostics: PlaybackNetworkDiagnostics? = null,
    private val autoplaySession: AutoplaySession? = null
) {
    private var networkFailure: Pair<PlaybackException, PlaybackNetworkDiagnostics.Snapshot>? = null
    val youtubeHttpDiagnostics = YoutubeHttpDiagnostics(player)
    private val recoveryGuard = PlayerHttpErrorRecovery.RecoveryGuard()
    private val background403Policy = Background403RecoveryPolicy()
    private data class PendingBackground403(val queue: PlayQueue, val item: PlayQueueItem, val task: Runnable)
    private var pendingBackground403: PendingBackground403? = null
    private val rejectedFormatRecoveryGuard = PlayerHttpErrorRecovery.OneShotRecoveryGuard()
    private val decoderRecoveryGuard = PlayerHttpErrorRecovery.OneShotRecoveryGuard()
    private val surfaceRecoveryGuard = PlayerHttpErrorRecovery.OneShotRecoveryGuard()
    private var audioDecoderRecoveryItem: Pair<Int, String>? = null
    private val audioDecoderRecoveryTracks = mutableSetOf<String?>()
    private val audioTrackRecoveryGuard = PlayerHttpErrorRecovery.OneShotRecoveryGuard()
    private val liveStallRecoveryGuard = PlayerHttpErrorRecovery.OneShotRecoveryGuard()
    private val liveHlsRefreshGuard = PlayerHttpErrorRecovery.OneShotRecoveryGuard()
    private val liveDashRefreshGuard = PlayerHttpErrorRecovery.RecoveryGuard()
    private val vodRejections = LiveMedia403RecoveryPolicy()
    private data class PendingVodRefresh(val track: Int, val start: Long, val task: Runnable)
    private var pendingVodRefresh: PendingVodRefresh? = null
    private val liveMedia403Policy = LiveMedia403RecoveryPolicy()
    private val liveUrlRecoveryHealth = LiveUrlRecoveryHealth()
    private val liveManifestRefresher = LiveManifestRefresher(player, videoResolver::isDvrRequiredForLiveStream)
    private val recoveryHandler = Handler(Looper.getMainLooper())
    private val bufferingWatchdog = org.schabi.newpipe.player.autoplay.NonLiveBufferingWatchdog(player, autoplaySession) { engine, item ->
        if (isYoutubeVideo(engine, item)) {
            clearVodFailures()
            refreshVodSource(engine, item, "no buffer progress")
        }
    }
    private var pendingMediaUrlRecovery: Runnable? = null
    private var pendingLiveStallRecovery: Runnable? = null
    private var pendingLiveSegmentRecovery: Runnable? = null
    private var lastPlayingLiveKey: String? = null
    private var recoveringLiveKey: String? = null
    private var liveReadySince: Long? = null
    private val livePreparationRecovery = LivePreparationRecovery(
        player,
        onArchive = {
            videoResolver.clearLiveDvrRequirement()
            videoResolver.clearLiveHlsFallback()
        },
        onStopped = { error, reason ->
            if (!player.exoPlayerIsNull()) player.exoPlayer.pause()
            player.changeState(Player.STATE_PAUSED)
            val message = when (reason) {
                LivePreparationRecovery.StopReason.EXHAUSTED -> R.string.live_recovery_exhausted
                LivePreparationRecovery.StopReason.ENDED -> R.string.live_recovery_ended
                LivePreparationRecovery.StopReason.UNAVAILABLE -> R.string.live_recovery_unavailable
            }
            createErrorNotification(error, "livePreparation=${reason.name}", message)
            eventDispatcher.notifyPlayerError(error, true)
        }
    )

    fun onPlayerError(error: PlaybackException) {
        youtubeHttpDiagnostics.finish(resumed = false)
        bufferingWatchdog.cancel()
        clearVodFailures()
        networkFailure = if (PlaybackNetworkDiagnostics.isRelevant(error)) {
            networkDiagnostics?.snapshot(player.playbackPresentationMode, player.playWhenReady)?.let { snapshot ->
                Log.i(Player.TAG, "Playback network context: ${snapshot.describe()}")
                error to snapshot
            }
        } else {
            null
        }
        liveUrlRecoveryHealth.reset()
        liveReadySince = null
        cancelPendingLiveStallRecovery()
        Log.e(Player.TAG, "ExoPlayer - onPlayerError() called with:", error)
        if (player.playQueue?.item?.let { it.isRadio || it.isLiveTv } == true) {
            val message = if (player.playQueue?.item?.isLiveTv == true) R.string.tv_playback_failed else R.string.radio_playback_failed
            Toast.makeText(player.context, message, Toast.LENGTH_LONG).show()
            player.onPlaybackShutdown()
            return
        }
        if (InvidiousMediaOrigins.isBlockedOrigin(error)) {
            // A trust-policy denial cannot be fixed by retrying a URL or advancing the queue.
            cancelPendingBackground403()
            player.saveStreamProgressState()
            cancelPendingMediaUrlRecovery()
            cancelPendingLiveSegmentRecovery()
            livePreparationRecovery.reset()
            liveMedia403Policy.clearFailureWindow()
            if (!player.exoPlayerIsNull()) player.exoPlayer.pause()
            player.changeState(Player.STATE_PAUSED)
            createErrorNotification(error, toastMessageRes = R.string.invidious_media_origin_blocked)
            eventDispatcher.notifyPlayerError(error, true)
            return
        }
        if (player.videoAdjustments.recover(error)) return

        player.saveStreamProgressState()
        if (tryRecoverFromPendingLiveSegmentFailure(error)) return
        cancelPendingLiveSegmentRecovery()
        liveMedia403Policy.clearFailureWindow()
        if (livePreparationRecovery.recover(error)) return
        if (tryRecoverFromVideoSurfaceFailure(error) ||
            tryRecoverFromAudioDecoderOutputFailure(error) ||
            tryRecoverFromAudioTrackInitFailure(error)
        ) {
            return
        }

        val downloaded = org.schabi.newpipe.player.mediaitem.MediaItemTag.from(player.exoPlayer.currentMediaItem)
            .flatMap { it.maybeStreamInfo }.orElse(null) as? org.schabi.newpipe.download.DownloadedStreamInfo
        if (downloaded != null && org.schabi.newpipe.download.DownloadedCopyRepository.reject(downloaded)) {
            player.setRecovery()
            player.reloadPlayQueueManager()
            return
        }
        if (tryRecoverFromYouTubeVideoDecoderFailure(error)) {
            return
        }
        if (tryRecoverFromMediaUrlFailure(error)) {
            return
        }

        val invidiousMediaFailure = error.errorCode == ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE &&
            generateSequence(error as Throwable) { it.cause }.any { it is InvidiousMediaResponse.InvalidResponseException }
        if (error.errorCode != ERROR_CODE_BEHIND_LIVE_WINDOW && !invidiousMediaFailure &&
            autoplaySession?.handlePlaybackFailure(error) == true
        ) {
            createErrorNotification(error, "autoplay=failed-item")
            eventDispatcher.notifyPlayerError(error, true)
            return
        }

        var isCatchableException = false
        when (error.errorCode) {
            ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                isCatchableException = true
                player.prepareForLiveSeek()
                player.exoPlayer.seekToDefaultPosition()
                player.exoPlayer.prepare()
                player.onBuffering()
            }

            ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE -> {
                if (invidiousMediaFailure) {
                    isCatchableException = true
                    if (!player.exoPlayerIsNull()) {
                        player.exoPlayer.pause()
                    }
                    player.changeState(Player.STATE_PAUSED)
                    createErrorNotification(error, toastMessageRes = R.string.invidious_media_error)
                } else if (!player.exoPlayerIsNull()) {
                    player.playQueue?.error()
                }
            }

            ERROR_CODE_IO_BAD_HTTP_STATUS,
            ERROR_CODE_IO_FILE_NOT_FOUND,
            ERROR_CODE_IO_NO_PERMISSION,
            ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
            ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> {
                if (!player.exoPlayerIsNull()) {
                    player.playQueue?.error()
                }
            }

            ERROR_CODE_TIMEOUT,
            ERROR_CODE_IO_UNSPECIFIED,
            ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            ERROR_CODE_UNSPECIFIED -> {
                player.setRecovery()
                player.reloadPlayQueueManager()
            }

            else -> player.onPlaybackShutdown()
        }

        if (!isCatchableException) {
            createErrorNotification(error)
        }
        eventDispatcher.notifyPlayerError(error, isCatchableException)
    }

    fun onPlayWhenReadyChanged(playWhenReady: Boolean) {
        livePreparationRecovery.onPlayWhenReadyChanged(playWhenReady)
        if (!playWhenReady) {
            clearVodFailures()
            bufferingWatchdog.cancel()
        }
        if (!playWhenReady) autoplaySession?.cancelReadyCheck()
        if (!playWhenReady) {
            cancelPendingBackground403()
            liveUrlRecoveryHealth.reset()
            liveReadySince = null
            cancelPendingLiveStallRecovery()
            cancelPendingLiveSegmentRecovery()
            liveMedia403Policy.clearFailureWindow()
        } else if (!player.exoPlayerIsNull()) {
            // Resuming during an existing buffering state does not emit a new state event.
            onPlaybackStateChanged(player.exoPlayer.playbackState)
        }
    }

    fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState != Media3Player.STATE_READY) liveUrlRecoveryHealth.reset()
        livePreparationRecovery.onPlaybackStateChanged(playbackState)
        autoplaySession?.onPlaybackStateChanged(playbackState)
        bufferingWatchdog.onState(playbackState)
        val item = player.playQueue?.item
        val key = item?.let { "${it.serviceId}:${it.url}" }
        when (playbackState) {
            Media3Player.STATE_READY -> {
                cancelPendingBackground403()
                cancelPendingLiveStallRecovery()
                if (item != null && !player.isNormalLive() && isYouTubeManifestLive(item) &&
                    player.exoPlayer.isCurrentMediaItemSeekable && player.exoPlayer.duration > 60_000L
                ) {
                    videoResolver.requireDvrForLiveStream(item.url)
                }
                if (key != lastPlayingLiveKey) liveReadySince = null
                if (player.playWhenReady && liveReadySince == null) {
                    liveReadySince = SystemClock.elapsedRealtime()
                }
                recoveringLiveKey = null
                lastPlayingLiveKey = if (item != null && player.playWhenReady &&
                    isRecoverableLiveManifest(item)
                ) {
                    key
                } else {
                    null
                }
            }

            Media3Player.STATE_BUFFERING -> {
                // A successful recovery must not exhaust DASH refresh for the whole broadcast.
                // Brief READY flickers still count as the same failure and retain the HLS limit.
                val readySince = liveReadySince
                liveReadySince = null
                if (key == lastPlayingLiveKey && readySince != null &&
                    SystemClock.elapsedRealtime() - readySince >= LIVE_RECOVERY_STABLE_MILLIS
                ) {
                    liveDashRefreshGuard.reset()
                }
                if (key == null ||
                    !player.playWhenReady || item == null || !isRecoverableLiveManifest(item) ||
                    pendingLiveStallRecovery != null
                ) {
                    return
                }

                // Initial manifest/segment loading gets more time than a playback interruption.
                // Metadata can arrive after BUFFERING; onEvents rechecks eligibility then.
                val timeout = if (key != lastPlayingLiveKey && key != recoveringLiveKey) {
                    LIVE_STARTUP_TIMEOUT_MILLIS
                } else {
                    LIVE_STALL_TIMEOUT_MILLIS
                }
                val watchedQueue = player.playQueue ?: return
                val watchedEngine = player.getExoPlayer() ?: return
                var lastBufferedPosition = watchedEngine.bufferedPosition
                var lastPlaybackPosition = watchedEngine.currentPosition
                var lastProgressAt = SystemClock.elapsedRealtime()
                val recovery = object : Runnable {
                    override fun run() {
                        if (pendingLiveStallRecovery !== this) return
                        pendingLiveStallRecovery = null
                        val queue = player.playQueue ?: return
                        val currentItem = queue.item ?: return
                        if (queue !== watchedQueue || currentItem !== item || player.getExoPlayer() !== watchedEngine) return
                        val currentKey = "${currentItem.serviceId}:${currentItem.url}"
                        val info = player.currentStreamInfo.orElse(null) ?: return
                        if (currentKey != key || !player.playWhenReady || player.exoPlayerIsNull() ||
                            player.exoPlayer.playbackState != Media3Player.STATE_BUFFERING ||
                            !isRecoverableLiveManifest(currentItem)
                        ) {
                            return
                        }

                        // Buffering alone is not a deadlock: slow downloads can still fill the
                        // buffer. Restart only after a full interval without playback/buffer progress.
                        val engine = player.exoPlayer
                        val now = SystemClock.elapsedRealtime()
                        if (engine.bufferedPosition > lastBufferedPosition ||
                            engine.currentPosition > lastPlaybackPosition
                        ) {
                            lastProgressAt = now
                        }
                        lastBufferedPosition = engine.bufferedPosition
                        lastPlaybackPosition = engine.currentPosition
                        if (now - lastProgressAt < timeout) {
                            pendingLiveStallRecovery = this
                            recoveryHandler.postDelayed(this, LIVE_STALL_POLL_MILLIS)
                            return
                        }

                        if (!player.isNormalLive() &&
                            (videoResolver.isDvrRequiredForLiveStream(info.url) || canFallBackToLiveHls(currentItem))
                        ) {
                            if (!prepareFullLiveDashRecovery(currentItem, key)) return
                        } else if (canFallBackToLiveHls(currentItem)) {
                            if (!liveStallRecoveryGuard.acquire(key)) return
                            Log.w(Player.TAG, "Live DASH stalled after recovery; retrying with HLS")
                            videoResolver.preferHlsForLiveStream(info.url)
                            queue.unsetRecovery(queue.index)
                        } else {
                            if (!liveHlsRefreshGuard.acquire(key)) return
                            Log.w(Player.TAG, "Live HLS stalled while buffering; refreshing stream URLs once")
                            player.setRecovery()
                            videoResolver.preferHlsForLiveStream(info.url)
                            invalidateMediaCaches(currentItem)
                        }
                        // Reloading may emit IDLE then BUFFERING without ever reaching READY.
                        // Keep this key so a stalled HLS fallback can still be recovered.
                        recoveringLiveKey = key
                        player.reloadPlayQueueManager()
                    }
                }
                pendingLiveStallRecovery = recovery
                recoveryHandler.postDelayed(recovery, LIVE_STALL_POLL_MILLIS)
            }

            else -> {
                cancelPendingLiveStallRecovery()
                lastPlayingLiveKey = null
                liveReadySince = null
            }
        }
    }

    @JvmOverloads
    fun onPositionDiscontinuity(sameItemSeek: Boolean = false) {
        clearVodFailures()
        bufferingWatchdog.positionChanged()
        liveUrlRecoveryHealth.reset()
        if (sameItemSeek && pendingLiveStallRecovery != null) {
            // A DVR seek can stay in BUFFERING. Give the new target its own load interval
            // without restoring spent retry budgets or inheriting the previous deadline.
            cancelPendingLiveStallRecovery()
            if (player.getExoPlayer()?.playbackState == Media3Player.STATE_BUFFERING) {
                onPlaybackStateChanged(Media3Player.STATE_BUFFERING)
            }
        }
    }

    fun resetRecovery() {
        youtubeHttpDiagnostics.reset()
        autoplaySession?.cancelReadyCheck()
        clearVodFailures()
        vodRejections.reset()
        bufferingWatchdog.reset()
        networkFailure = null
        liveUrlRecoveryHealth.reset()
        livePreparationRecovery.reset()
        cancelPendingBackground403()
        background403Policy.reset()
        cancelPendingMediaUrlRecovery()
        cancelPendingLiveStallRecovery()
        cancelPendingLiveSegmentRecovery()
        lastPlayingLiveKey = null
        liveReadySince = null
        recoveringLiveKey = null
        recoveryGuard.reset()
        rejectedFormatRecoveryGuard.reset()
        videoResolver.clearRejectedVideoStream()
        decoderRecoveryGuard.reset()
        audioDecoderRecoveryItem = null
        audioDecoderRecoveryTracks.clear()
        player.clearAudioDecoderFallback()
        audioTrackRecoveryGuard.reset()
        surfaceRecoveryGuard.reset()
        liveStallRecoveryGuard.reset()
        liveHlsRefreshGuard.reset()
        liveDashRefreshGuard.reset()
        liveMedia403Policy.reset()
        videoResolver.clearRejectedVideoCodecFamily()
        videoResolver.clearLiveHlsFallback()
        videoResolver.clearLiveDvrRequirement()
    }

    private fun isRecoverableLiveManifest(item: PlayQueueItem): Boolean {
        return isYouTubeManifestLive(item) && usesVideoSource()
    }

    // Both video UIs use VideoPlaybackResolver, including while their renderer is disabled
    // in the background. The dedicated audio player owns a different source path.
    private fun usesVideoSource(): Boolean = player.videoPlayerSelected() || player.popupPlayerSelected()

    private fun isYouTubeManifestLive(item: PlayQueueItem): Boolean {
        val info = player.currentStreamInfo.orElse(null) ?: return false
        return info.url == item.url && info.serviceId == item.serviceId &&
            info.streamType == StreamType.LIVE_STREAM &&
            PlayerHttpErrorRecovery.isYouTubeService(item.serviceId) &&
            PlaybackResolver.isManifestOnlyYoutubeLive(info)
    }

    private fun isYoutubeVideo(engine: ExoPlayer, item: PlayQueueItem): Boolean {
        if (!PlayerHttpErrorRecovery.isYouTubeService(item.serviceId) || item.isLocalMedia || item.isRadio ||
            item.isLiveTv || engine.isCurrentMediaItemLive || !usesVideoSource()
        ) {
            return false
        }
        val info = player.currentStreamInfo.orElse(null) ?: return false
        return info !is org.schabi.newpipe.download.DownloadedStreamInfo && info.url == item.url &&
            info.serviceId == item.serviceId && info.streamType == StreamType.VIDEO_STREAM
    }

    private fun clearVodFailures() {
        pendingVodRefresh?.task?.let(recoveryHandler::removeCallbacks)
        pendingVodRefresh = null
        vodRejections.clearFailureWindow()
    }

    private fun refreshVodSource(engine: ExoPlayer, item: PlayQueueItem, reason: String) {
        val itag = player.selectedVideoStream.orElse(null)?.itag
        Log.w(
            Player.TAG,
            "YouTube video refresh ($reason), positionMs=${engine.currentPosition}, " +
                "bufferedMs=${engine.totalBufferedDuration}, itag=$itag"
        )
        // The normal extractor retains its public watch/producer fallback and eligibility checks.
        invalidateMediaCaches(item)
    }

    private fun onVodRejection(engine: ExoPlayer, item: PlayQueueItem, track: Int, start: Long) {
        val queue = player.playQueue ?: return
        fun eligible() = player.getExoPlayer() === engine && player.playQueue === queue && queue.item === item &&
            engine.currentMediaItemIndex == queue.index && player.playWhenReady && isActivePlaybackState(engine) &&
            !player.isPlaybackBlockedByVpn() && pendingMediaUrlRecovery == null && isYoutubeVideo(engine, item)
        if (!eligible() || pendingVodRefresh != null ||
            !vodRejections.onRejectedSegment(item.url, track, start, SystemClock.elapsedRealtime())
        ) {
            return
        }
        // Leave the Media3 callback before rebuilding. Fatal errors, successful retries,
        // seeks and pauses can supersede the queued action.
        val refresh = Runnable {
            pendingVodRefresh = null
            if (!eligible()) return@Runnable
            bufferingWatchdog.cancel()
            refreshVodSource(engine, item, "repeated HTTP 403, track=$track, segmentMs=$start")
            player.setRecovery()
            youtubeHttpDiagnostics.refreshing(item)
            player.reloadPlayQueueManager()
        }
        pendingVodRefresh = PendingVodRefresh(track, start, refresh)
        recoveryHandler.post(refresh)
    }

    /** Refresh rejected media URLs before the existing buffer has drained. */
    internal fun onLiveMediaSegmentRejected(engine: ExoPlayer, trackType: Int, mediaStartMs: Long) {
        val item = player.playQueue?.item ?: return
        if (player.getExoPlayer() === engine && isYoutubeVideo(engine, item)) {
            onVodRejection(engine, item, trackType, mediaStartMs)
            return
        }
        if (player.getExoPlayer() !== engine || !player.playWhenReady ||
            !isActivePlaybackState(engine) ||
            !isYouTubeManifestLive(item) || pendingLiveSegmentRecovery != null
        ) {
            return
        }
        liveUrlRecoveryHealth.reset()
        if (!liveMedia403Policy.onRejectedSegment(
                "${item.serviceId}:${item.url}",
                trackType,
                mediaStartMs,
                SystemClock.elapsedRealtime(),
                if (videoResolver.isDvrRequiredForLiveStream(item.url)) engine.totalBufferedDuration else C.TIME_UNSET,
                engine.playbackParameters.speed
            )
        ) {
            return
        }

        val serviceId = item.serviceId
        val url = item.url
        val recovery = Runnable {
            pendingLiveSegmentRecovery = null
            val currentItem = player.playQueue?.item ?: return@Runnable
            if (player.getExoPlayer() !== engine || !player.playWhenReady ||
                !isActivePlaybackState(engine) ||
                currentItem.serviceId != serviceId || currentItem.url != url ||
                !isYouTubeManifestLive(currentItem)
            ) {
                return@Runnable
            }
            Log.w(Player.TAG, "Repeated live media HTTP 403; refreshing stream URLs")
            cancelPendingMediaUrlRecovery()
            cancelPendingLiveStallRecovery()
            val refreshing = liveManifestRefresher.refresh(engine, currentItem) { refreshed ->
                if (player.getExoPlayer() !== engine || player.playQueue?.item !== currentItem || !player.playWhenReady) return@refresh
                if (refreshed) {
                    if (engine.playbackState == Media3Player.STATE_BUFFERING) onPlaybackStateChanged(Media3Player.STATE_BUFFERING)
                } else {
                    reloadRejectedLiveSource(currentItem)
                }
            }
            if (!refreshing) reloadRejectedLiveSource(currentItem)
        }
        pendingLiveSegmentRecovery = recovery
        recoveryHandler.post(recovery)
    }

    internal fun onLiveMediaSegmentLoaded(engine: ExoPlayer, trackType: Int, mediaStartMs: Long) {
        val item = player.playQueue?.item ?: return
        if (player.getExoPlayer() === engine && player.playWhenReady && isYoutubeVideo(engine, item)) {
            if (pendingVodRefresh?.let { it.track == trackType && it.start == mediaStartMs } == true) clearVodFailures()
            vodRejections.onLoadedSegment(item.url, trackType, mediaStartMs, SystemClock.elapsedRealtime(), engine.isPlaying)
            return
        }
        if (player.getExoPlayer() !== engine || !player.playWhenReady ||
            !isYouTubeManifestLive(item)
        ) {
            return
        }
        // Sliding live windows can keep currentPosition nearly constant at the live edge.
        // Compare positions in the underlying period so normal window updates still count.
        val timeline = engine.currentTimeline
        val periodOffsetMs = if (timeline != null && engine.currentMediaItemIndex in 0 until timeline.windowCount) {
            timeline.getWindow(engine.currentMediaItemIndex, Timeline.Window()).positionInFirstPeriodUs
                .takeUnless { it == C.TIME_UNSET }?.div(1_000) ?: 0L
        } else {
            0L
        }
        if (liveUrlRecoveryHealth.onProgress(
                "${item.serviceId}:${item.url}",
                SystemClock.elapsedRealtime(),
                engine.currentPosition + periodOffsetMs,
                engine.isPlaying
            )
        ) {
            // A later interruption on a healthy broadcast gets its own bounded URL budget.
            // Manifest downloads or READY flickers without playback progress do not replenish it.
            recoveryGuard.reset()
        }
        liveMedia403Policy.onLoadedSegment(
            "${item.serviceId}:${item.url}",
            trackType,
            mediaStartMs,
            SystemClock.elapsedRealtime(),
            engine.playbackState == Media3Player.STATE_READY
        )
    }

    internal fun tryRecoverFromPendingLiveSegmentFailure(error: PlaybackException): Boolean {
        if (pendingLiveSegmentRecovery == null ||
            PlayerHttpErrorRecovery.findInvalidResponseCode(error) != 403
        ) {
            return false
        }
        val item = player.playQueue?.item ?: return false
        if (!isYouTubeManifestLive(item)) return false

        Log.w(
            Player.TAG,
            "Fatal live media HTTP 403 arrived during early recovery; reloading fresh URLs"
        )
        cancelPendingLiveSegmentRecovery()
        liveMedia403Policy.clearFailureWindow()
        reloadRejectedLiveSource(item)
        return true
    }

    private fun isActivePlaybackState(engine: ExoPlayer): Boolean {
        return engine.playbackState == Media3Player.STATE_READY ||
            engine.playbackState == Media3Player.STATE_BUFFERING
    }

    private fun prepareFullLiveDashRecovery(item: PlayQueueItem, key: String): Boolean {
        if (liveDashRefreshGuard.acquireAttempt(key) == null) {
            // HLS can discard hours of DVR history. Stop after bounded DASH retries
            // instead of silently changing the user's Full live selection.
            player.setRecovery()
            player.exoPlayer.pause()
            player.changeState(Player.STATE_PAUSED)
            val error = PlaybackException(
                "Full live DVR recovery exhausted; retry playback or select Normal live",
                null,
                ERROR_CODE_TIMEOUT
            )
            createErrorNotification(error, "liveDvrRecovery=exhausted")
            eventDispatcher.notifyPlayerError(error, true)
            return false
        }
        Log.w(Player.TAG, "Full live DASH stalled; refreshing URLs while preserving rewind")
        player.setRecovery()
        invalidateMediaCaches(item)
        recoveringLiveKey = key
        return true
    }

    private fun canFallBackToLiveHls(item: PlayQueueItem): Boolean {
        val info = player.currentStreamInfo.orElse(null) ?: return false
        return PlayerHttpErrorRecovery.isYouTubeService(item.serviceId) &&
            PlaybackResolver.isManifestOnlyYoutubeLive(info) &&
            info.dashMpdUrl.isNotEmpty() &&
            !videoResolver.isHlsPreferredForLiveStream(info.url) &&
            usesVideoSource()
    }

    private fun cancelPendingLiveStallRecovery() {
        pendingLiveStallRecovery?.let(recoveryHandler::removeCallbacks)
        pendingLiveStallRecovery = null
    }

    private fun cancelPendingLiveSegmentRecovery() {
        liveManifestRefresher.cancel()
        pendingLiveSegmentRecovery?.let(recoveryHandler::removeCallbacks)
        pendingLiveSegmentRecovery = null
    }

    private fun reloadRejectedLiveSource(item: PlayQueueItem) {
        player.setRecovery()
        player.onBuffering()
        invalidateMediaCaches(item)
        recoveringLiveKey = "${item.serviceId}:${item.url}"
        player.reloadPlayQueueManager()
    }

    internal fun tryRecoverFromVideoSurfaceFailure(error: PlaybackException): Boolean {
        val releasedCodec = error.errorCode == PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK &&
            generateSequence(error as Throwable) { it.cause }.any {
                it is android.media.MediaCodec.CodecException &&
                    it.message?.contains("setSurface()") == true &&
                    it.message?.contains("Released state") == true
            }
        val detachTimeout = error.errorCode == PlaybackException.ERROR_CODE_TIMEOUT &&
            generateSequence(error as Throwable) { it.cause }.any {
                it is androidx.media3.exoplayer.ExoTimeoutException &&
                    it.timeoutOperation ==
                    androidx.media3.exoplayer.ExoTimeoutException.TIMEOUT_OPERATION_DETACH_SURFACE
            }
        if ((!releasedCodec && !detachTimeout) || player.exoPlayerIsNull()) {
            return false
        }
        val item = player.playQueue?.item ?: return false
        if (!surfaceRecoveryGuard.acquire("${item.serviceId}:${item.url}")) return false

        Log.w(Player.TAG, "Rebuilding playback with safe surface switching after output failure")
        cancelPendingMediaUrlRecovery()
        player.onBuffering()
        player.restartForSurfaceRecovery()
        return true
    }

    internal fun tryRecoverFromAudioDecoderOutputFailure(error: PlaybackException): Boolean {
        val rendererType = (error as? ExoPlaybackException)
            ?.rendererFormat
            ?.sampleMimeType
            ?.let { MimeTypes.getTrackType(it) }
            ?: if (error.message?.contains("MediaCodecAudioRenderer") == true) {
                C.TRACK_TYPE_AUDIO
            } else {
                C.TRACK_TYPE_UNKNOWN
            }
        if (!PlayerHttpErrorRecovery.isRecoverableAudioDecoderOutputFailure(
                error.errorCode,
                rendererType,
                error
            ) || player.exoPlayerIsNull()
        ) {
            return false
        }

        val item = player.playQueue?.item ?: return false
        val recoveryItem = item.serviceId to item.url
        if (audioDecoderRecoveryItem != recoveryItem) {
            audioDecoderRecoveryItem = recoveryItem
            audioDecoderRecoveryTracks.clear()
        }
        // A language switch needs its own attempt; returning to an already failed track must
        // not replenish the budget or cause an endless AAC/Opus recovery cycle.
        val trackId = player.selectedAudioStream.orElse(null)?.audioTrackId
        if (!audioDecoderRecoveryTracks.add(trackId)) return false

        if ((error as? ExoPlaybackException)?.rendererFormat?.sampleMimeType == MimeTypes.AUDIO_AAC) {
            player.enableAudioDecoderFallback(item)
        }
        Log.w(Player.TAG, "Recreating playback engine after audio decoder output failure")
        player.setRecovery()
        player.onBuffering()
        cancelPendingMediaUrlRecovery()
        player.restartForAudioTrackRecovery()
        return true
    }

    private fun tryRecoverFromAudioTrackInitFailure(error: PlaybackException): Boolean {
        if (!PlayerHttpErrorRecovery.isRecoverableAudioTrackInitFailure(error.errorCode)) {
            return false
        }

        val item = player.playQueue?.item ?: return false
        val recoveryKey = "${item.serviceId}:${item.url}"
        if (!audioTrackRecoveryGuard.acquire(recoveryKey)) {
            return false
        }

        Log.w(
            Player.TAG,
            "Recreating playback engine after AudioTrack initialization failure"
        )
        player.setRecovery()
        player.onBuffering()
        cancelPendingMediaUrlRecovery()
        player.restartForAudioTrackRecovery()
        return true
    }
    private fun tryRecoverFromYouTubeVideoDecoderFailure(error: PlaybackException): Boolean {
        val item = player.playQueue?.item ?: return false
        if (!PlayerHttpErrorRecovery.isYouTubeService(item.serviceId)) {
            return false
        }

        val quality = player.currentMetadata?.maybeQuality?.orElse(null) ?: return false
        val stream = player.selectedVideoStream.orElse(null)
            ?: (error as? ExoPlaybackException)?.rendererFormat?.id?.let { formatId ->
                quality.sortedVideoStreams.firstOrNull { candidate ->
                    candidate.itag.toString() == formatId
                }
            }
            ?: return false
        val rendererType = (error as? ExoPlaybackException)
            ?.rendererFormat
            ?.sampleMimeType
            ?.let(MimeTypes::getTrackType)
            ?: if (error.message?.contains("MediaCodecVideoRenderer") == true) {
                C.TRACK_TYPE_VIDEO
            } else {
                C.TRACK_TYPE_UNKNOWN
            }
        if (!PlayerHttpErrorRecovery.isRecoverableVideoDecoderFailure(
                error.errorCode,
                rendererType,
                stream
            )
        ) {
            return false
        }

        val retryLowerLegacyAvc = isLegacyAvcInputBufferFailure(
            error,
            rendererType,
            stream
        )
        val hasAlternative = if (retryLowerLegacyAvc) {
            quality.sortedVideoStreams.any { candidate -> candidate.itag != stream.itag }
        } else {
            VideoPlaybackResolver.hasAlternativeCodecFamily(
                quality.sortedVideoStreams,
                stream.codec
            )
        }
        if (!hasAlternative) {
            return false
        }

        val recoveryKey = "${item.serviceId}:${item.url}"
        if (!decoderRecoveryGuard.acquire(recoveryKey)) {
            return false
        }

        val recoveryMessage = if (retryLowerLegacyAvc) {
            "Retrying YouTube playback after a legacy AVC decoder failure " +
                "with a different representation"
        } else {
            "Retrying YouTube playback after video decoder failure " +
                "with a different codec family"
        }
        Log.w(Player.TAG, recoveryMessage)
        player.setRecovery()
        player.onBuffering()
        cancelPendingMediaUrlRecovery()
        if (retryLowerLegacyAvc) {
            videoResolver.rejectVideoStreamForCurrentItem(item.url, stream.itag)
        } else {
            videoResolver.rejectVideoCodecFamilyForStream(item.url, stream.codec)
        }
        PlayerDataSource.invalidateYoutubeManifestCaches()
        player.reloadPlayQueueManager()
        return true
    }

    private fun isLegacyAvcInputBufferFailure(
        error: PlaybackException,
        rendererType: Int,
        stream: VideoStream
    ): Boolean {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.N_MR1 ||
            error.errorCode != PlaybackException.ERROR_CODE_DECODING_FAILED ||
            rendererType != C.TRACK_TYPE_VIDEO ||
            !stream.codec.orEmpty().startsWith("avc1", ignoreCase = true)
        ) {
            return false
        }

        return generateSequence<Throwable>(error) { it.cause }.any { cause ->
            cause is IllegalStateException && cause.stackTrace.any { frame ->
                frame.className == "android.media.MediaCodec" &&
                    frame.methodName == "dequeueInputBuffer"
            }
        }
    }
    private fun tryRecoverFromMediaUrlFailure(error: PlaybackException): Boolean {
        val queue = player.playQueue ?: return false
        val item = queue.item ?: return false
        val pending = pendingBackground403
        if (pending != null) {
            if (pending.queue === queue && pending.item === item && background403Eligible(error, item)) return true
            cancelPendingBackground403()
        }
        if (!PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(error, item)) {
            return false
        }

        val recoveryKey = "${item.serviceId}:${item.url}"
        val attempt = recoveryGuard.acquireAttempt(recoveryKey)
        if (attempt == null) {
            Log.w(
                Player.TAG,
                "Media URL recovery exhausted after " +
                    "${PlayerHttpErrorRecovery.RecoveryGuard.MAX_ATTEMPTS} attempts"
            )
            cancelPendingMediaUrlRecovery()
            if (background403Eligible(error, item) && scheduleBackground403(queue, item, recoveryKey)) return true
            invalidateMediaCaches(item)
            recoveryGuard.reset()
            if (tryRecoverFromLiveDashHttpFailure(error, item) ||
                tryRecoverFromRejectedYouTubeVideo(error, item)
            ) {
                return true
            }
            if (autoplaySession?.handlePlaybackFailure(error) != true) {
                if (!player.exoPlayerIsNull()) player.exoPlayer.pause()
                player.changeState(Player.STATE_PAUSED)
            }
            createErrorNotification(
                error,
                "recovery=exhausted, attempts=" +
                    "${PlayerHttpErrorRecovery.RecoveryGuard.MAX_ATTEMPTS}/" +
                    PlayerHttpErrorRecovery.RecoveryGuard.MAX_ATTEMPTS
            )
            eventDispatcher.notifyPlayerError(error, true)
            return true
        }

        player.setRecovery()
        player.onBuffering()
        cancelPendingMediaUrlRecovery()

        val recoveryItemServiceId = item.serviceId
        val recoveryItemUrl = item.url
        val recovery = Runnable {
            pendingMediaUrlRecovery = null
            val currentQueueItem = player.playQueue?.item ?: return@Runnable
            if (currentQueueItem.serviceId != recoveryItemServiceId ||
                currentQueueItem.url != recoveryItemUrl
            ) {
                return@Runnable
            }

            val responseCode = PlayerHttpErrorRecovery.findInvalidResponseCode(error)
            Log.w(
                Player.TAG,
                "Refreshing StreamInfo after recoverable media URL failure" +
                    " (status=${responseCode ?: "network"}, attempt=${attempt.number}/" +
                    "${PlayerHttpErrorRecovery.RecoveryGuard.MAX_ATTEMPTS})"
            )
            player.selectedVideoStream
                .filter { stream ->
                    PlayerHttpErrorRecovery.shouldAvoidAndroidVrAv1HfrStream(error, stream)
                }
                .ifPresent { stream ->
                    videoResolver.rejectVideoStreamOnce(recoveryItemUrl, stream.itag)
                }
            invalidateMediaCaches(item)
            if (responseCode == 403) youtubeHttpDiagnostics.refreshing(item)
            player.reloadPlayQueueManager()
        }
        pendingMediaUrlRecovery = recovery
        recoveryHandler.postDelayed(recovery, attempt.delayMillis)
        return true
    }

    private fun background403Eligible(error: PlaybackException, item: PlayQueueItem): Boolean {
        val type = player.currentStreamInfo.orElse(null)?.streamType
        return Background403RecoveryPolicy.eligible(
            PlayerHttpErrorRecovery.findInvalidResponseCode(error),
            PlayerHttpErrorRecovery.isYouTubeService(item.serviceId),
            player.playbackPresentationMode == PlaybackPresentationMode.AUDIO_BACKGROUND,
            type == StreamType.VIDEO_STREAM || type == StreamType.AUDIO_STREAM,
            player.playWhenReady,
            !player.isPlaybackBlockedByVpn()
        ) && !item.isLocalMedia
    }

    private fun scheduleBackground403(queue: PlayQueue, item: PlayQueueItem, key: String): Boolean {
        val attempt = background403Policy.acquire(key, SystemClock.elapsedRealtime()) ?: return false
        player.setRecovery()
        player.onBuffering()
        val recovery = Runnable {
            pendingBackground403 = null
            if (player.playQueue !== queue || queue.item !== item || !player.playWhenReady ||
                player.exoPlayerIsNull() || player.isPlaybackBlockedByVpn() ||
                player.playbackPresentationMode != PlaybackPresentationMode.AUDIO_BACKGROUND
            ) {
                return@Runnable
            }

            Log.w(Player.TAG, "Refreshing background VOD after exhausted quick HTTP 403 retries (delayed attempt ${attempt.number})")
            invalidateMediaCaches(item)
            youtubeHttpDiagnostics.refreshing(item)
            player.reloadPlayQueueManager()
        }
        pendingBackground403 = PendingBackground403(queue, item, recovery)
        recoveryHandler.postDelayed(recovery, attempt.delayMillis)
        return true
    }

    private fun cancelPendingBackground403() {
        pendingBackground403?.task?.let(recoveryHandler::removeCallbacks)
        pendingBackground403 = null
    }

    private fun tryRecoverFromRejectedYouTubeVideo(
        error: PlaybackException,
        item: PlayQueueItem
    ): Boolean {
        val info = player.currentStreamInfo.orElse(null) ?: return false
        val selected = player.selectedVideoStream.orElse(null) ?: return false
        if (!PlayerHttpErrorRecovery.isYouTubeService(item.serviceId) ||
            !player.videoPlayerSelected() || info.streamType != StreamType.VIDEO_STREAM ||
            !PlayerHttpErrorRecovery.isRejectedVideoFormat(error, selected) ||
            (info.videoStreams + info.videoOnlyStreams).none {
                it.itag > 0 && it.itag != selected.itag
            } ||
            !rejectedFormatRecoveryGuard.acquire("${item.serviceId}:${item.url}")
        ) {
            return false
        }

        Log.w(Player.TAG, "Fresh YouTube URLs remain rejected; trying another video format once")
        player.setRecovery()
        player.onBuffering()
        videoResolver.rejectVideoStreamForCurrentItem(item.url, selected.itag)
        youtubeHttpDiagnostics.refreshing(item)
        player.reloadPlayQueueManager()
        return true
    }

    internal fun tryRecoverFromLiveDashHttpFailure(
        error: PlaybackException,
        item: PlayQueueItem
    ): Boolean {
        if (!player.isNormalLive() ||
            PlayerHttpErrorRecovery.findInvalidResponseCode(error) != 403 ||
            !canFallBackToLiveHls(item) ||
            !liveStallRecoveryGuard.acquire("${item.serviceId}:${item.url}")
        ) {
            return false
        }

        val info = player.currentStreamInfo.orElse(null) ?: return false
        val queue = player.playQueue ?: return false
        Log.w(Player.TAG, "Live DASH HTTP 403 recovery exhausted; retrying with HLS")
        videoResolver.preferHlsForLiveStream(info.url)
        recoveringLiveKey = "${item.serviceId}:${item.url}"
        lastPlayingLiveKey = null
        queue.unsetRecovery(queue.index)
        player.onBuffering()
        player.reloadPlayQueueManager()
        return true
    }

    private fun cancelPendingMediaUrlRecovery() {
        pendingMediaUrlRecovery?.let(recoveryHandler::removeCallbacks)
        pendingMediaUrlRecovery = null
    }

    private fun invalidateMediaCaches(item: PlayQueueItem) {
        if (PlayerHttpErrorRecovery.isYouTubeService(item.serviceId)) {
            PlayerDataSource.invalidateYoutubeManifestCaches()
        }
        InfoCache.getInstance().removeInfo(item.serviceId, item.url, InfoCache.Type.STREAM)
    }

    private fun createErrorNotification(
        error: PlaybackException,
        recoveryDiagnostic: String? = null,
        toastMessageRes: Int = R.string.error_report_notification_toast
    ) {
        val metadata = player.currentMetadata
        val liveDenied = metadata?.serviceId == org.schabi.newpipe.extractor.ServiceList.NicoNico.serviceId &&
            metadata.streamType == StreamType.LIVE_STREAM && PlayerHttpErrorRecovery.findInvalidResponseCode(error) == 403
        val diagnosticSuffix = buildString {
            if (liveDenied) append(" [NicoNico live source returned HTTP 403]")
            PlayerHttpErrorRecovery.buildSafeErrorContext(error)?.let { safeErrorContext ->
                append(" [$safeErrorContext]")
            }
            recoveryDiagnostic?.let { diagnostic ->
                append(" [$diagnostic]")
            }
            if (PlaybackNetworkDiagnostics.isRelevant(error)) {
                networkFailure?.takeIf { it.first === error }?.second?.let {
                    append(" [networkAtError: ${it.describe()}]")
                }
                networkDiagnostics?.snapshot(player.playbackPresentationMode, player.playWhenReady)?.let {
                    append(" [networkAtReport: ${it.describe()}]")
                }
            }
        }

        val errorInfo = if (metadata == null) {
            ErrorInfo(
                error,
                UserAction.PLAY_STREAM,
                "Player error[type=${error.errorCodeName}] occurred, " +
                    "currentMetadata is null$diagnosticSuffix"
            )
        } else {
            ErrorInfo(
                error,
                UserAction.PLAY_STREAM,
                "Player error[type=${error.errorCodeName}] occurred while playing " +
                    "${metadata.streamUrl}$diagnosticSuffix",
                metadata.serviceId,
                metadata.streamUrl
            )
        }
        val message = if (liveDenied && toastMessageRes == R.string.error_report_notification_toast) {
            R.string.niconico_live_denied
        } else {
            toastMessageRes
        }
        ErrorUtil.createNotification(player.context, errorInfo, message)
    }

    private companion object {
        const val LIVE_STALL_POLL_MILLIS = 1_000L
        const val LIVE_STALL_TIMEOUT_MILLIS = 10_000L
        const val LIVE_STARTUP_TIMEOUT_MILLIS = 30_000L
        const val LIVE_RECOVERY_STABLE_MILLIS = 30_000L
    }
}
