/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import android.util.Log
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Maybe
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.functions.Action
import io.reactivex.rxjava3.functions.Consumer
import org.schabi.newpipe.R
import org.schabi.newpipe.download.DownloadedStreamInfo
import org.schabi.newpipe.learning.LearningSessionTracker
import org.schabi.newpipe.local.history.HistoryRecordManager
import org.schabi.newpipe.local.history.LiveResumeRepository
import org.schabi.newpipe.local.playlist.LocalLikeSource
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.recommendations.DownloadedWatchSession
import org.schabi.newpipe.recommendations.RecommendationWatchTracker
import org.schabi.newpipe.util.StreamTypeUtil

/** Owns playback history persistence and active learning-session accounting. */
internal class PlayerHistoryController(private val player: Player) {
    private val privacy = PlaybackHistoryPrivacy(player.prefs)
    private val recommendations = RecommendationWatchTracker(player.context)
    private val downloadedRecommendations = DownloadedWatchSession(player.context, recommendations, { item ->
        !isPrivate() && player.currentItem === item && player.playQueue?.item === item
    })
    private val learningSessions = LearningSessionTracker(player.context)
    private val updates = CompositeDisposable()
    private val radioHistory = RadioSongHistoryController(player.context, updates)
    private val liveTvHistory = LiveTvHistoryController(player.context, updates)
    private val liveResume = LiveResumeRepository(player.context)

    fun beginQueue(queue: PlayQueue) = privacy.bind(queue)

    fun isPrivate(): Boolean = privacy.isPrivate(player.playQueue)

    fun onRadioMetadata(metadata: androidx.media3.common.Metadata) {
        if (isPrivate()) {
            radioHistory.onPlayback(null, false)
            return
        }
        radioHistory.onMetadata(currentDirectItem()?.takeIf { it.isRadio }, metadata, player.isPlaying)
    }

    fun onPlaybackEvents() {
        if (isPrivate()) {
            radioHistory.onPlayback(null, false)
            liveTvHistory.clear()
            return
        }
        val loaded = currentDirectItem()
        radioHistory.onPlayback(loaded?.takeIf { it.isRadio }, player.isPlaying)
        val selected = player.playQueue?.item
        if (selected?.isLiveTv == true) recommendations.stop()
        liveTvHistory.onPlayback(selected, loaded, player.isPlaying)
    }

    private fun currentDirectItem(): PlayQueueItem? {
        if (player.exoPlayerIsNull()) return null
        val tag = MediaItemTag.from(player.exoPlayer.currentMediaItem).orElse(null)
        return (tag as? LocalMediaItemTag)?.item
    }

    /** The playback intent owns this lookup separately from pending history writes. */
    fun restoreStreamState(
        item: PlayQueueItem,
        onSuccess: Consumer<in PlaybackResumeState>,
        onError: Consumer<in Throwable>,
        onComplete: Action
    ): Disposable {
        val profileId = ProfileManager.getActiveProfileId(player.context)
        val generation = LiveResumeRepository.generation(profileId)
        val ordinary: Maybe<PlaybackResumeState> = if (StreamTypeUtil.isLiveStream(item.streamType)) {
            Maybe.empty()
        } else {
            records().loadStreamState(item).map<PlaybackResumeState> { PlaybackResumeState.OnDemand(it) }
        }
        return liveResume.load(profileId, item)
            .map<PlaybackResumeState> { PlaybackResumeState.Live(it, generation) }
            .switchIfEmpty(ordinary)
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe(onSuccess, onError, onComplete)
    }

    fun registerViewed() {
        if (isPrivate()) return
        val item = player.currentItem
        if (item?.isLocalMedia == true) {
            registerViewed(item)
        } else {
            val info = player.currentStreamInfo.orElse(null)
            val source = (info as? DownloadedStreamInfo)?.let(LocalLikeSource::from)
            if (source != null && item != null) {
                downloadedRecommendations.start(item, source)
            } else {
                downloadedRecommendations.clear()
                if (info != null) recommendations.start(info, autoplay = item?.isAutoQueued == true)
            }
            if (info != null) updates.add(records().onViewed(info, item).onErrorComplete().subscribe())
        }
    }

    fun registerViewed(item: PlayQueueItem) {
        if (isPrivate()) return
        if (item.isLocalMedia) downloadedRecommendations.start(item) else downloadedRecommendations.clear()
        updates.add(records().onViewed(item).onErrorComplete().subscribe())
    }

    fun saveProgress(progressMillis: Long) {
        if (isPrivate() || !isWatchHistoryEnabled()) {
            return
        }
        if (player.saveLiveResume()) return
        val item = player.currentItem
        if (item?.isLocalMedia == true) {
            updates.add(
                records().saveStreamState(item, progressMillis)
                    .observeOn(AndroidSchedulers.mainThread())
                    .onErrorComplete()
                    .subscribe()
            )
            return
        }

        player.currentStreamInfo.ifPresent { info ->
            if (Player.DEBUG) {
                Log.d(
                    Player.TAG,
                    "saveStreamProgressState() called with: progressMillis=$progressMillis, " +
                        "currentMetadata=[${info.name}]"
                )
            }
            updates.add(
                records().saveStreamState(info, progressMillis)
                    .observeOn(AndroidSchedulers.mainThread())
                    .doOnError { error ->
                        if (Player.DEBUG) {
                            error.printStackTrace()
                        }
                    }
                    .onErrorComplete()
                    .subscribe()
            )
        }
    }

    fun updateLearningSession() {
        if (isPrivate()) {
            downloadedRecommendations.clear()
            learningSessions.discard()
            return
        }
        recommendations.update(player.currentState == Player.STATE_PLAYING)
        learningSessions.update(
            player.currentItem,
            player.currentState == Player.STATE_PLAYING,
            player.audioPlayerSelected()
        )
    }

    fun stopLearningSession() {
        downloadedRecommendations.suspend()
        if (isPrivate()) learningSessions.discard() else learningSessions.stop()
    }

    fun clear() {
        downloadedRecommendations.clear()
        recommendations.close()
        learningSessions.close()
        liveTvHistory.clear()
        updates.clear()
        privacy.close()
    }

    // The player service can outlive the activity that switched profiles.
    private fun records(): HistoryRecordManager = HistoryRecordManager(player.context)

    private fun isWatchHistoryEnabled(): Boolean = player.prefs.getBoolean(
        player.context.getString(R.string.enable_watch_history_key),
        true
    )
}
