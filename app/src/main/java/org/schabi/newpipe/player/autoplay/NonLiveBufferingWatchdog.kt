/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.autoplay

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.media3.common.Player as Media3Player
import androidx.media3.exoplayer.ExoPlayer
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem

/** A stalled regular stream gets at most one source rebuild per selected item. */
internal class NonLiveBufferingWatchdog(
    private val player: Player,
    private val autoplaySession: AutoplaySession?,
    private val beforeReload: (ExoPlayer, PlayQueueItem) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null
    private var watchedEngine: ExoPlayer? = null
    private var watchedItem: PlayQueueItem? = null
    private var attemptedQueue: PlayQueue? = null
    private var attemptedItem: PlayQueueItem? = null

    fun onState(state: Int) {
        if (state != Media3Player.STATE_BUFFERING || autoplaySession == null) {
            cancel()
            return
        }
        val engine = player.getExoPlayer() ?: return
        val queue = player.playQueue ?: return
        val item = queue.item ?: return
        if (!eligible(engine, queue, item)) {
            cancel()
            return
        }
        if (pending != null && watchedEngine === engine && watchedItem === item) return
        cancel()
        watchedEngine = engine
        watchedItem = item
        val progress = BufferingProgress(engine.currentPosition, engine.bufferedPosition, SystemClock.elapsedRealtime())
        val task = object : Runnable {
            override fun run() {
                if (pending !== this) return
                if (!eligible(engine, queue, item)) {
                    cancel()
                    return
                }
                if (!progress.stalled(engine.currentPosition, engine.bufferedPosition, SystemClock.elapsedRealtime())) {
                    handler.postDelayed(this, POLL_MILLIS)
                    return
                }
                cancel()
                if (attemptedQueue !== queue || attemptedItem !== item) {
                    attemptedQueue = queue
                    attemptedItem = item
                    beforeReload(engine, item)
                    player.setRecovery()
                    player.reloadPlayQueueManager()
                } else if (!autoplaySession.handleStalledItem(queue, item)) {
                    engine.pause()
                    engine.stop()
                    player.changeState(Player.STATE_PAUSED)
                    Toast.makeText(player.context, R.string.regular_playback_stalled, Toast.LENGTH_LONG).show()
                }
            }
        }
        pending = task
        handler.postDelayed(task, POLL_MILLIS)
    }

    private fun eligible(engine: ExoPlayer, queue: PlayQueue, item: PlayQueueItem): Boolean = player.getExoPlayer() === engine && player.playQueue === queue && queue.item === item &&
        autoplaySession?.owns(queue) == true && player.playWhenReady &&
        engine.playbackState == Media3Player.STATE_BUFFERING && engine.currentMediaItemIndex == queue.index &&
        !engine.isCurrentMediaItemLive && !item.isLocalMedia && !item.isRadio && !item.isLiveTv &&
        item.streamType in setOf(StreamType.VIDEO_STREAM, StreamType.AUDIO_STREAM) &&
        !player.isPlaybackBlockedByVpn()

    fun positionChanged() {
        cancel()
        player.getExoPlayer()?.let { onState(it.playbackState) }
    }

    fun reset() {
        cancel()
        attemptedQueue = null
        attemptedItem = null
    }

    fun cancel() {
        pending?.let(handler::removeCallbacks)
        pending = null
        watchedEngine = null
        watchedItem = null
    }

    companion object {
        private const val POLL_MILLIS = 1_000L
    }
}

internal class BufferingProgress(
    private var position: Long,
    private var buffered: Long,
    private var progressAt: Long
) {
    fun stalled(newPosition: Long, newBuffered: Long, now: Long): Boolean {
        if (newPosition > position || newBuffered > buffered) progressAt = now
        // A renderer may repeatedly discard and refill the same range. Only a new
        // high-water mark counts until a seek or item change starts a fresh watch.
        position = maxOf(position, newPosition)
        buffered = maxOf(buffered, newBuffered)
        return now - progressAt >= TIMEOUT_MILLIS
    }

    companion object {
        const val TIMEOUT_MILLIS = 30_000L
    }
}
