/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.math.MathUtils
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import io.reactivex.rxjava3.disposables.CompositeDisposable
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.helper.AudioReactor
import org.schabi.newpipe.player.helper.LoadController
import org.schabi.newpipe.player.helper.PlayerHelper
import org.schabi.newpipe.player.playback.MediaSourceManager
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.resolver.PlaybackResolver
import org.schabi.newpipe.player.ui.PlayerUi

/** Owns player-engine lifecycle, queue-manager lifetime, and recovery positions. */
internal class PlayerLifecycleController(
    private val player: Player,
    private val context: Context,
    private val service: PlayerService,
    private val renderFactory: DefaultRenderersFactory,
    private val audioController: PlayerAudioController,
    private val broadcastController: PlayerBroadcastController,
    private val errorController: PlayerErrorController,
    private val historyController: PlayerHistoryController,
    private val thumbnailController: PlayerThumbnailController,
    private val localMetadataController: PlayerLocalMetadataController,
    private val sleepTimerController: SleepTimerPlaybackController,
    private val progressController: PlayerProgressController,
    private val playbackParametersController: PlaybackParametersController,
    private val streamItemDisposable: CompositeDisposable
) {
    companion object {
        private const val AUDIO_TRACK_RECOVERY_DELAY_MILLIS = 300L
    }

    private var playQueueManager: MediaSourceManager? = null
    private val engineRecoveryHandler = Handler(Looper.getMainLooper())
    private var pendingAudioTrackRecoveryRestart: Runnable? = null

    fun initPlayback(queue: PlayQueue, playOnReady: Boolean) {
        player.beginLiveResumeQueue(queue)
        player.liveQualityController.resetForNewItem()
        cancelPendingAudioTrackRecoveryRestart()
        val trackSelectionParameters = player.getTrackSelectorForLifecycle()?.parameters
        destroyPlayer()
        initPlayer(playOnReady, trackSelectionParameters)
        playbackParametersController.setStream(queue.item)
        val skipSilence = player.prefs.getBoolean(
            context.getString(R.string.playback_skip_silence_key),
            player.playbackSkipSilence
        )
        val parameters = PlayerHelper.retrievePlaybackParametersFromPrefs(player)
        val initialSpeed = PlaybackParametersController.resolvePlaybackSpeed(
            queue.item?.streamType,
            null,
            parameters.speed
        )
        playbackParametersController.applyParameters(
            initialSpeed,
            parameters.pitch,
            skipSilence
        )

        player.setPlayQueueForLifecycle(queue)
        queue.init()
        player.radioNowPlayingController.bindQueue(queue)
        player.exoPlayer.shuffleModeEnabled = queue.isShuffled
        sleepTimerController.onQueueReplaced()
        reloadPlayQueueManager()
        player.UIs().call(PlayerUi::initPlayback)
        player.applyPlayerVolume()
        player.notifyQueueUpdateToListeners()
        player.notifySleepTimerUpdateToListeners()
    }

    /** Replace only the engine; keep queue ordering, pause state and the running sleep timer. */
    fun restartForVideoAdjustments() {
        restartEnginePreservingPlaybackState(
            delayMillis = 0,
            resetErrorRecovery = true
        )
    }

    /**
     * Rebuild the engine after Android fails to allocate an AudioTrack.
     *
     * A short delay after releasing the failed engine gives older Android audio services time to
     * reclaim native AudioTrack resources before a replacement engine requests a new track.
     */
    fun restartForAudioTrackRecovery() {
        restartEnginePreservingPlaybackState(
            delayMillis = AUDIO_TRACK_RECOVERY_DELAY_MILLIS,
            resetErrorRecovery = false
        )
    }

    /** Rebuild with safe surface switching without resetting the one-shot error budget. */
    fun restartForSurfaceRecovery() {
        restartEnginePreservingPlaybackState(delayMillis = 0, resetErrorRecovery = false)
    }

    private fun restartEnginePreservingPlaybackState(
        delayMillis: Long,
        resetErrorRecovery: Boolean
    ) {
        cancelPendingAudioTrackRecoveryRestart()

        val queue = player.playQueue ?: return
        val previous = player.getExoPlayer() ?: return
        val playOnReady = previous.playWhenReady
        val parameters = previous.playbackParameters
        val repeatMode = previous.repeatMode
        val shuffle = previous.shuffleModeEnabled
        val trackSelectionParameters = player.getTrackSelectorForLifecycle()?.parameters
        if (!previous.currentTimeline.isEmpty) {
            queue.setRecovery(queue.index, previous.currentPosition.coerceAtLeast(0))
        }

        destroyPlayer(
            preserveQueue = true,
            resetErrorRecovery = resetErrorRecovery
        )

        val restart = Runnable {
            pendingAudioTrackRecoveryRestart = null
            if (player.playQueue !== queue || !player.exoPlayerIsNull()) {
                return@Runnable
            }

            initPlayer(playOnReady, trackSelectionParameters)
            player.exoPlayer.apply {
                playbackParameters = parameters
                this.repeatMode = repeatMode
                shuffleModeEnabled = shuffle
            }
            playbackParametersController.refreshSkipSilence()
            reloadPlayQueueManager()
            player.UIs().call(PlayerUi::initPlayback)
            player.applyPlayerVolume()
            player.notifyPlaybackUpdateToListeners()
        }

        if (delayMillis > 0) {
            pendingAudioTrackRecoveryRestart = restart
            engineRecoveryHandler.postDelayed(restart, delayMillis)
        } else {
            restart.run()
        }
    }

    fun destroy() {
        if (Player.DEBUG) Log.d(Player.TAG, "destroy() called")
        runPlaybackCleanup(
            { cancelPendingAudioTrackRecoveryRestart() },
            { thumbnailController.cancel() },
            { localMetadataController.cancel() },
            { sleepTimerController.clear() },
            { player.saveStreamProgressState() },
            { setRecovery() },
            { player.stopActivityBinding() },
            { destroyPlayer() },
            { broadcastController.unregister() },
            { historyController.clear() },
            { progressController.clear() },
            { streamItemDisposable.clear() },
            { player.clearLiveResume() },
            { player.UIs().destroyAll(Any::class.java) }
        )
    }

    fun setRecovery() {
        val queue = player.playQueue ?: return
        if (player.exoPlayerIsNull()) return
        // The queue synchronizer consumes explicit timestamps/resume positions once the media
        // source is ready. UI attachment must not replace that pending seek with the engine's 0.
        val item = queue.item ?: return
        if (item !== player.currentItem &&
            item.recoveryPosition != org.schabi.newpipe.player.playqueue.PlayQueueItem.RECOVERY_UNSET
        ) {
            return
        }
        if (player.exoPlayer.currentTimeline.isEmpty) return
        val position = MathUtils.clamp(
            player.exoPlayer.currentPosition,
            0,
            player.exoPlayer.duration
        )
        setRecovery(queue.index, position)
    }

    internal fun disposePlayQueueManager() {
        val manager = playQueueManager
        playQueueManager = null
        manager?.dispose()
    }

    fun reloadPlayQueueManager() {
        disposePlayQueueManager()
        playQueueManager = player.playQueue?.let {
            MediaSourceManager(player, it) { org.schabi.newpipe.player.helper.PlaybackBufferSettings.preparationWindow(context) }
        }
    }

    fun shutdown() {
        if (Player.DEBUG) Log.d(Player.TAG, "onPlaybackShutdown() called")
        service.destroyPlayerAndStopService()
    }

    fun smoothStopForImmediateReusing() {
        player.exoPlayer.stop()
        setRecovery()
        player.UIs().call(PlayerUi::smoothStopForImmediateReusing)
    }

    private fun initPlayer(
        playOnReady: Boolean,
        trackSelectionParameters: TrackSelectionParameters? = null
    ) {
        if (Player.DEBUG) {
            Log.d(Player.TAG, "initPlayer() called with: playOnReady = [$playOnReady]")
        }
        val trackSelector = DefaultTrackSelector(context, org.schabi.newpipe.player.helper.PlaybackQualitySelection.create()).apply {
            if (trackSelectionParameters != null) {
                setParameters(trackSelectionParameters)
            }
        }
        val loadController = LoadController(org.schabi.newpipe.player.helper.PlaybackBufferSettings.createLoadControl(context))
        val exoPlayer = ExoPlayer.Builder(context, renderFactory)
            .setTrackSelector(trackSelector)
            .setBandwidthMeter(player.getBandwidthMeterForLifecycle())
            .setLoadControl(loadController)
            .setLivePlaybackSpeedControl(LiveBufferHeadroom.create())
            .setUsePlatformDiagnostics(false)
            .build()
        player.setTrackSelectorForLifecycle(trackSelector)
        player.setLoadControllerForLifecycle(loadController)
        player.setExoPlayerForLifecycle(exoPlayer)
        player.videoAdjustments.attach(exoPlayer)
        player.playbackInformation.attach(exoPlayer)
        player.abRepeat.attach(exoPlayer)
        player.subtitleTiming.setOffset(0)
        exoPlayer.addListener(player.subtitleTiming)
        exoPlayer.addListener(player)
        exoPlayer.addAnalyticsListener(LiveMediaLoadRecovery(exoPlayer, errorController))
        if (Player.DEBUG) {
            exoPlayer.addAnalyticsListener(
                LiveLoadDiagnostics(exoPlayer) {
                    player.currentStreamInfo.orElse(null)?.let {
                        PlaybackResolver.isManifestOnlyYoutubeLive(it)
                    } == true || player.playQueue?.item?.let {
                        PlayerHttpErrorRecovery.isYouTubeService(it.serviceId) &&
                            it.streamType in setOf(StreamType.LIVE_STREAM, StreamType.AUDIO_LIVE_STREAM)
                    } == true
                }
            )
        }
        exoPlayer.playWhenReady = playOnReady
        exoPlayer.setSeekParameters(PlayerHelper.getSeekParameters(context))
        exoPlayer.setWakeMode(C.WAKE_MODE_NETWORK)
        exoPlayer.setHandleAudioBecomingNoisy(true)
        audioController.attachAudioSession(exoPlayer.audioSessionId)
        player.setAudioReactorForLifecycle(AudioReactor(context, exoPlayer, audioController.volume::setFocusMultiplier))
        broadcastController.register()
        player.UIs().call(PlayerUi::initPlayer)
        player.updateAudioTunneling()
    }

    private fun destroyPlayer(
        preserveQueue: Boolean = false,
        resetErrorRecovery: Boolean = true
    ) {
        if (Player.DEBUG) Log.d(Player.TAG, "destroyPlayer() called")
        val exoPlayer = player.getExoPlayer()
        val trackSelector = player.getTrackSelectorForLifecycle()
        val loadController = player.getLoadControllerForLifecycle()
        // Stop receiving playback errors before UIs detach their video surfaces. Each cleanup
        // step must still run if an earlier controller, surface or provider throws.
        runPlaybackCleanup(
            { if (resetErrorRecovery) errorController.resetRecovery() },
            { if (!preserveQueue) playbackParametersController.clearLiveCatchup() },
            { historyController.stopLearningSession() },
            { player.videoAdjustments.detach() },
            { player.radioNowPlayingController.detach() },
            { player.playbackInformation.detach() },
            { player.abRepeat.detach() },
            { exoPlayer?.removeListener(player.subtitleTiming) },
            { player.subtitleTiming.setOffset(0) },
            { exoPlayer?.removeListener(player) },
            { player.UIs().call(PlayerUi::destroyPlayer) },
            { audioController.releaseAudioSession() },
            { disposePlayQueueManager() },
            { releasePlaybackEngine(exoPlayer, player::disposeAudioReactorForLifecycle) },
            { player.clearExoPlayerForLifecycle() },
            { if (trackSelector != null) player.clearTrackSelectorForLifecycle(trackSelector) },
            { if (loadController != null) player.clearLoadControllerForLifecycle(loadController) },
            { if (player.isProgressLoopRunning) player.stopProgressLoop() },
            { if (!preserveQueue) player.playQueue?.dispose() },
            { org.schabi.newpipe.player.widget.PlaybackWidget.update(context, null) }
        )
    }

    private fun cancelPendingAudioTrackRecoveryRestart() {
        pendingAudioTrackRecoveryRestart?.let(engineRecoveryHandler::removeCallbacks)
        pendingAudioTrackRecoveryRestart = null
    }

    private fun setRecovery(queuePosition: Int, windowPosition: Long) {
        val queue = player.playQueue ?: return
        if (queue.size() <= queuePosition) return
        if (Player.DEBUG) {
            Log.d(
                Player.TAG,
                "Setting recovery, queue: $queuePosition, pos: $windowPosition"
            )
        }
        queue.setRecovery(queuePosition, windowPosition)
    }
}
