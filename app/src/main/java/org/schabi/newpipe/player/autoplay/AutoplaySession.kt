/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.autoplay

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player as Media3Player
import androidx.media3.datasource.HttpDataSource
import org.schabi.newpipe.R
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.error.ServiceRestrictionMessages
import org.schabi.newpipe.error.StreamUnavailableErrorClassifier
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.helper.PlayerHelper
import org.schabi.newpipe.player.mediaitem.ExceptionTag
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.mediasource.FailedMediaSource
import org.schabi.newpipe.player.playqueue.LazyQueueItems
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.recommendations.LocalRecommendations

/** Runtime-only recovery and reserve. Never change explicit queue items or persist failed URLs. */
internal class AutoplaySession(private val player: Player) {
    private val handler = Handler(Looper.getMainLooper())
    private var owner: PlayQueue? = null
    private var profile = ""
    private var privateSession = false
    private var privacyTicket = -1L
    private var reserve = emptyList<PlayQueueItem>()
    private var reserveSettings = AutoplaySettings()
    private val offered = LinkedHashSet<Pair<Int, String>>()
    private val dismissed = LinkedHashSet<Pair<Int, String>>()
    private var offeredItem: PlayQueueItem? = null
    private var reason = AutoplayReason.RELATED
    private var readyCheck: Runnable? = null
    private val budget = AutoplayFailureBudget()

    fun bind(queue: PlayQueue) {
        if (owner === queue) return
        cancelReadyCheck()
        owner = queue
        profile = ProfileManager.getActiveProfileId(player.context)
        privateSession = IncognitoMode.isEnabled(player.context)
        privacyTicket = IncognitoMode.capturePublicSession(player.context)
        reserve = emptyList()
        budget.reset()
        offered.clear()
        dismissed.clear()
        offeredItem = null
        reason = AutoplayReason.RELATED
    }

    fun owns(queue: PlayQueue): Boolean = owner === queue && player.playQueue === queue &&
        profile == ProfileManager.getActiveProfileId(player.context) &&
        privateSession == IncognitoMode.isEnabled(player.context) &&
        (privateSession || IncognitoMode.isPublicSessionCurrent(player.context, privacyTicket))

    private fun enabled(queue: PlayQueue): Boolean = owns(queue) && queue.isComplete &&
        !queue.isShuffled && queue.learningPlaylistContext == null &&
        player.repeatMode == Media3Player.REPEAT_MODE_OFF && PlayerHelper.isAutoQueueEnabled(player.context)

    fun candidateAllowed(service: Int, url: String, settings: AutoplaySettings): Boolean = !budget.hasFailed(service, url) && (service to url) !in dismissed &&
        (!settings.avoidRepeated || (service to url) !in offered)

    private fun rememberOffer(item: PlayQueueItem) {
        offeredItem = item
        offered.add(item.serviceId to item.url)
        while (offered.size > 128) offered.remove(offered.first())
    }

    fun offer(queue: PlayQueue, candidates: List<PlayQueueItem>, selectionReason: AutoplayReason = AutoplayReason.RELATED) {
        if (!enabled(queue) || queue.index != queue.size() - 1) return
        val settings = AutoplaySettings.read(player.context)
        val eligible = candidates.filter { candidateAllowed(it.serviceId, it.url, settings) }
        val next = eligible.firstOrNull() ?: return
        next.isAutoQueued = true
        reserve = eligible.drop(1).take(AutoplayFailureBudget.MAX_FAILURES - 1)
        reserveSettings = settings
        reason = selectionReason
        rememberOffer(next)
        queue.append(listOf(next))
    }

    data class Preview(val queue: PlayQueue, val current: PlayQueueItem, val next: PlayQueueItem, val reason: AutoplayReason)

    fun preview(): Preview? {
        val queue = player.playQueue ?: return null
        if (!enabled(queue)) return null
        val current = queue.item ?: return null
        val next = queue.getItem(queue.index + 1)?.takeIf { it.isAutoQueued } ?: return null
        return Preview(queue, current, next, if (offeredItem === next) reason else AutoplayReason.RELATED)
    }

    /** A stale dialog cannot remove a new next item or an explicitly selected queue entry. */
    fun dismissPreview(preview: Preview, notInterested: Boolean): Boolean {
        val current = this.preview() ?: return false
        if (current.queue !== preview.queue || current.current !== preview.current || current.next !== preview.next) return false
        val item = current.next
        dismissed.add(item.serviceId to item.url)
        while (dismissed.size > 128) dismissed.remove(dismissed.first())
        if (notInterested && !privateSession && !player.isPlaybackHistoryPrivate()) {
            LocalRecommendations.excludeAutoplay(player.context, profile, privacyTicket, item.serviceId, item.url)
        }
        current.queue.remove(current.queue.index + 1)
        appendReserve(current.queue, AutoplaySettings.read(player.context))
        return true
    }

    private fun appendReserve(queue: PlayQueue, settings: AutoplaySettings) {
        if (!enabled(queue) || queue.index != queue.size() - 1 || reserveSettings != settings) return
        val next = reserve.firstOrNull { candidate ->
            candidateAllowed(candidate.serviceId, candidate.url, settings) &&
                LazyQueueItems.matchingRemoteUrls(queue.streams, candidate.serviceId, setOf(candidate.url)).isEmpty()
        } ?: return
        reserve = reserve.dropWhile { it !== next }.drop(1)
        next.isAutoQueued = true
        rememberOffer(next)
        queue.append(listOf(next))
    }

    fun onFailedTag(tag: ExceptionTag) {
        val engine = player.getExoPlayer() ?: return
        val queue = player.playQueue ?: return
        val failed = tag.getMaybeExtras(FailedMediaSource::class.java).orElse(null)?.stream ?: return
        handler.post {
            if (player.getExoPlayer() === engine && player.playQueue === queue &&
                queue.item === failed && MediaItemTag.from(engine.currentMediaItem).orElse(null) === tag
            ) {
                val error = tag.errors.firstOrNull()
                handleFailure(queue, failed, error != null && itemFailure(error))
            }
        }
    }

    fun handlePlaybackFailure(error: PlaybackException): Boolean {
        val queue = player.playQueue ?: return false
        val item = queue.item ?: return false
        if (player.currentItem !== item) return false
        return handleFailure(queue, item, itemFailure(error))
    }

    fun handleStalledItem(queue: PlayQueue, item: PlayQueueItem): Boolean = handleFailure(queue, item, true)

    private fun itemFailure(error: Throwable): Boolean {
        if (ServiceRestrictionMessages.kind(error) != null || !ErrorInfo.isReportable(error)) return false
        if (StreamUnavailableErrorClassifier.isKnownUnavailable(error)) return true
        if (error is PlaybackException) {
            val response = generateSequence<Throwable>(error) { it.cause }.take(16)
                .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
            if (response?.responseCode in setOf(404, 410)) return true
            return error.errorCode in setOf(
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
                PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED
            )
        }
        return error is FailedMediaSource.MediaSourceResolutionException ||
            error is FailedMediaSource.StreamInfoLoadException && error.cause?.let {
                StreamUnavailableErrorClassifier.isKnownUnavailable(it)
            } == true
    }

    private fun handleFailure(queue: PlayQueue, item: PlayQueueItem, skipAllowed: Boolean): Boolean {
        if (!enabled(queue) || queue.item !== item || !item.isAutoQueued ||
            item.isLocalMedia || item.isRadio || item.isLiveTv || !player.playWhenReady
        ) {
            return false
        }
        val engine = player.getExoPlayer() ?: return false
        cancelReadyCheck()
        val settings = AutoplaySettings.read(player.context)
        if (settings.skipFailed && skipAllowed && !player.isPlaybackBlockedByVpn() && budget.record(item.serviceId, item.url)) {
            appendReserve(queue, settings)
            if (queue.index < queue.size() - 1) {
                queue.error()
                Toast.makeText(player.context, R.string.autoplay_failed_skipped, Toast.LENGTH_SHORT).show()
                return true
            }
        }
        reserve = emptyList()
        engine.pause()
        engine.stop()
        player.changeState(Player.STATE_PAUSED)
        Toast.makeText(player.context, R.string.autoplay_failed_stopped, Toast.LENGTH_LONG).show()
        return true
    }

    fun onPlaybackStateChanged(state: Int) {
        cancelReadyCheck()
        if (state != Media3Player.STATE_READY) return
        val engine = player.getExoPlayer() ?: return
        val queue = player.playQueue ?: return
        val item = queue.item ?: return
        if (!owns(queue) || !player.playWhenReady) return
        val start = engine.currentPosition
        val task = Runnable {
            readyCheck = null
            val tag = MediaItemTag.from(engine.currentMediaItem).orElse(null)
            if (player.getExoPlayer() === engine && owns(queue) && queue.item === item &&
                engine.isPlaying && tag !is ExceptionTag && tag?.streamUrl == item.url &&
                engine.currentPosition - start >= 1_000
            ) {
                budget.markProgress()
            }
        }
        readyCheck = task
        handler.postDelayed(task, 5_000)
    }

    fun cancelReadyCheck() {
        readyCheck?.let(handler::removeCallbacks)
        readyCheck = null
    }
}

internal class AutoplayFailureBudget {
    private val failed = LinkedHashSet<Pair<Int, String>>()
    private var consecutive = 0

    fun hasFailed(service: Int, url: String): Boolean = service to url in failed

    fun record(service: Int, url: String): Boolean {
        if (consecutive >= MAX_FAILURES || !failed.add(service to url)) return false
        while (failed.size > MAX_REMEMBERED) failed.remove(failed.first())
        consecutive++
        return true
    }

    fun markProgress() {
        consecutive = 0
    }

    fun reset() {
        consecutive = 0
        failed.clear()
    }

    companion object {
        const val MAX_FAILURES = 3
        private const val MAX_REMEMBERED = 64
    }
}
