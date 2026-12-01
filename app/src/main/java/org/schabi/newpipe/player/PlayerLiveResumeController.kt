/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.Timeline
import io.reactivex.rxjava3.core.Completable
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeStreamLinkHandlerFactory
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.local.history.LiveResumeRepository
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.DependentPreferenceHelper
import org.schabi.newpipe.util.StreamTypeUtil

/** Resolves a single resume against the actual broadcast timeline, never against metadata duration. */
internal class PlayerLiveResumeController(
    private val player: Player,
    private val repository: LiveResumeRepository = LiveResumeRepository(player.context)
) {
    private data class Pending(
        val queue: PlayQueue,
        val item: PlayQueueItem,
        val profileId: String,
        val historyGeneration: Long,
        val position: LiveResumePosition?
    )

    private var pending: Pending? = null
    private var sessionQueue: PlayQueue? = null
    private var sessionProfile: String? = null
    private var lastSampleElapsedMs = 0L

    fun beginQueue(queue: PlayQueue) {
        if (sessionQueue !== queue) {
            sessionQueue = queue
            sessionProfile = ProfileManager.getActiveProfileId(player.context)
            lastSampleElapsedMs = 0
        }
        if (pending?.queue !== queue) cancelPending()
    }

    fun prepare(queue: PlayQueue, state: PlaybackResumeState.Live) {
        val item = queue.item ?: return
        pending = Pending(queue, item, state.checkpoint.profileId, state.historyGeneration, LiveResumePosition.from(state.checkpoint))
    }

    /** Some extractors mislabel live media as VOD; a live timeline must discard that relative seek. */
    fun guardOnDemandResume(queue: PlayQueue, profileId: String) {
        val item = queue.item ?: return
        pending = Pending(queue, item, profileId, LiveResumeRepository.generation(profileId), null)
    }

    fun cancelPending() {
        pending = null
    }

    fun update() {
        val target = pending ?: return
        if (player.playQueue !== target.queue || target.queue.item !== target.item ||
            !profileMatches(target.profileId) || IncognitoMode.isEnabled(player.context) ||
            !DependentPreferenceHelper.getResumePlaybackEnabled(player.context) ||
            target.historyGeneration != LiveResumeRepository.generation(target.profileId)
        ) {
            cancelPending()
            return
        }
        val window = matchingWindow(target.item) ?: return
        // Placeholder/empty timelines have no broadcast identity. Keep waiting for source data.
        if (window.isPlaceholder) return
        val engine = player.getExoPlayer() ?: return
        if (engine.isPlayingAd) return
        pending = null
        if (!window.isLive) {
            if (target.position != null) persist(repository.clear(target.profileId, target.item))
            return
        }
        val position = target.position?.resolve(window, hasVideoBroadcastIdentity(target.item))
        // A missing anchor, a new broadcast, or an expired point starts at the safe live default.
        if (position == null) {
            persist(repository.clear(target.profileId, target.item))
            player.prepareForLiveSeek()
            engine.seekToDefaultPosition()
        } else {
            engine.seekTo(position)
        }
    }

    fun sample() {
        val engine = player.getExoPlayer() ?: return
        if (!engine.isCurrentMediaItemLive) return
        if (!engine.isPlaying) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastSampleElapsedMs < SAMPLE_INTERVAL_MS) return
        lastSampleElapsedMs = now
        saveCheckpoint()
    }

    /** Return true for live playback so callers never store it as ordinary progress. */
    fun saveCheckpoint(): Boolean {
        val queue = player.playQueue ?: return false
        val item = queue.item ?: return false
        val knownLive = StreamTypeUtil.isLiveStream(item.streamType)
        if (!LiveResumeRepository.eligible(item)) return knownLive
        val window = matchingWindow(item) ?: return knownLive
        val live = window.isLive
        val profile = sessionProfile ?: return live
        if (queue !== sessionQueue || !profileMatches(profile) || pending != null || window.isPlaceholder) return live
        val engine = player.getExoPlayer() ?: return live
        if (engine.isPlayingAd || engine.playbackState != Media3Player.STATE_READY) return live
        if (!live) {
            persist(repository.clear(profile, item))
            return false
        }
        if (window.durationMs <= 0) return true
        val point = LiveResumePosition.capture(window, engine.contentPosition, System.currentTimeMillis(), hasVideoBroadcastIdentity(item))
        persist(repository.record(profile, item, point))
        return true
    }

    fun clear() {
        cancelPending()
        sessionQueue = null
        sessionProfile = null
    }

    private fun matchingWindow(item: PlayQueueItem): Timeline.Window? {
        val engine = player.getExoPlayer() ?: return null
        val selected = player.playQueue ?: return null
        if (selected.item !== item || engine.currentMediaItemIndex != selected.index) return null
        // Queue synchronization performs its initial default seek after selecting the item.
        // A timeline that arrives first must not consume the pending checkpoint too early.
        if (player.currentItem !== item) return null
        val tag = MediaItemTag.from(engine.currentMediaItem).orElse(null) ?: return null
        if (tag.serviceId != item.serviceId || tag.streamUrl != item.url) return null
        val timeline = engine.currentTimeline
        val index = engine.currentMediaItemIndex
        if (timeline.isEmpty || index !in 0 until timeline.windowCount) return null
        return timeline.getWindow(index, Timeline.Window())
    }

    private fun profileMatches(profile: String): Boolean = profile == ProfileManager.getActiveProfileId(player.context)

    private fun hasVideoBroadcastIdentity(item: PlayQueueItem): Boolean {
        // The YouTube DASH parser intentionally uses epoch zero. Only a validated per-video
        // URL identifies that broadcast; channel/live endpoints may be reused for another one.
        return item.serviceId == ServiceList.YouTube.serviceId &&
            runCatching { YoutubeStreamLinkHandlerFactory.getInstance().getId(item.url) }.isSuccess
    }

    private fun persist(write: Completable) {
        write.subscribe({}, { error -> Log.w(Player.TAG, "Failed to save live resume checkpoint", error) })
    }

    companion object {
        private const val SAMPLE_INTERVAL_MS = 10_000L
    }
}
