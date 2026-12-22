package org.schabi.newpipe.player.helper

import androidx.media3.common.Timeline
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.mediaitem.MediaItemTag

/** Explicitly forward Java default methods: Kotlin interface delegation does not forward them. */
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
class LoadController @JvmOverloads constructor(
    private val delegate: LoadControl = DefaultLoadControl(),
    private val rebufferMs: Int = 0
) : LoadControl {
    @Volatile private var preloadingEnabled = true

    override fun onPrepared(playerId: PlayerId) {
        preloadingEnabled = true
        delegate.onPrepared(playerId)
    }

    override fun onTracksSelected(parameters: LoadControl.Parameters, trackGroups: TrackGroupArray, trackSelections: Array<out ExoTrackSelection?>) = delegate.onTracksSelected(parameters, trackGroups, trackSelections)

    override fun onStopped(playerId: PlayerId) {
        preloadingEnabled = true
        delegate.onStopped(playerId)
    }

    override fun onReleased(playerId: PlayerId) {
        preloadingEnabled = true
        delegate.onReleased(playerId)
    }

    override fun getAllocator(playerId: PlayerId): Allocator = delegate.getAllocator(playerId)

    override fun getBackBufferDurationUs(playerId: PlayerId): Long = delegate.getBackBufferDurationUs(playerId)

    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean = delegate.retainBackBufferFromKeyframe(playerId)

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean = preloadingEnabled && delegate.shouldContinueLoading(parameters)

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        if (delegate.shouldStartPlayback(parameters)) return true
        if (rebufferMs <= 0 || !parameters.rebuffering || !preloadingEnabled ||
            parameters.playbackPositionUs <= 0 || parameters.bufferedDurationUs <= 0 || parameters.mediaPeriodId.isAd
        ) {
            return false
        }

        // A Short can run out of media before it reaches the configured restart threshold.
        // Use the actual period, since a queue can advance while the player is buffering.
        val timeline = parameters.timeline
        val index = timeline.getIndexOfPeriod(parameters.mediaPeriodId.periodUid)
        if (index < 0) return false
        val period = timeline.getPeriod(index, Timeline.Period())
        if (period.durationUs <= parameters.playbackPositionUs) return false
        val remainingUs = period.durationUs - parameters.playbackPositionUs
        val remainingPlayoutUs = Util.getPlayoutDurationForMediaDuration(remainingUs, parameters.playbackSpeed)
        if (remainingPlayoutUs >= rebufferMs * 1000L) return false
        val window = timeline.getWindow(period.windowIndex, Timeline.Window())
        if (window.isLive || window.isDynamic || window.firstPeriodIndex != window.lastPeriodIndex) return false
        val tag = MediaItemTag.from(window.mediaItem).orElse(null) ?: return false
        if (tag.serviceId != ServiceList.YouTube.serviceId || tag.streamType != StreamType.VIDEO_STREAM) return false

        // The resolved YouTube watch URL does not always retain the Shorts flag. Only relax
        // an unreachable threshold, and leave loading, memory limits and end detection to Media3.
        val bufferedUs = Util.getPlayoutDurationForMediaDuration(parameters.bufferedDurationUs, parameters.playbackSpeed)
        return bufferedUs >= minOf(remainingPlayoutUs, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS * 1000L)
    }

    override fun shouldContinuePreloading(playerId: PlayerId, timeline: Timeline, mediaPeriodId: MediaPeriodId, bufferedDurationUs: Long): Boolean = delegate.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)

    // Retain the delegate's deprecated overloads for callers outside the current Media3 engine.
    override fun onPrepared() {
        preloadingEnabled = true
        delegate.onPrepared()
    }

    override fun onTracksSelected(
        playerId: PlayerId,
        timeline: Timeline,
        mediaPeriodId: MediaPeriodId,
        renderers: Array<out Renderer>,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>
    ) = delegate.onTracksSelected(playerId, timeline, mediaPeriodId, renderers, trackGroups, trackSelections)

    override fun onTracksSelected(
        timeline: Timeline,
        mediaPeriodId: MediaPeriodId,
        renderers: Array<out Renderer>,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>
    ) = delegate.onTracksSelected(timeline, mediaPeriodId, renderers, trackGroups, trackSelections)

    override fun onTracksSelected(renderers: Array<out Renderer>, trackGroups: TrackGroupArray, trackSelections: Array<out ExoTrackSelection?>) = delegate.onTracksSelected(renderers, trackGroups, trackSelections)

    override fun onStopped() {
        preloadingEnabled = true
        delegate.onStopped()
    }

    override fun onReleased() {
        preloadingEnabled = true
        delegate.onReleased()
    }

    override fun getBackBufferDurationUs(): Long = delegate.getBackBufferDurationUs()

    override fun retainBackBufferFromKeyframe(): Boolean = delegate.retainBackBufferFromKeyframe()

    override fun shouldContinueLoading(
        playbackPositionUs: Long,
        bufferedDurationUs: Long,
        playbackSpeed: Float
    ): Boolean {
        if (!preloadingEnabled) {
            return false
        }
        return delegate.shouldContinueLoading(playbackPositionUs, bufferedDurationUs, playbackSpeed)
    }

    override fun shouldStartPlayback(
        timeline: Timeline,
        mediaPeriodId: MediaPeriodId,
        bufferedDurationUs: Long,
        playbackSpeed: Float,
        rebuffering: Boolean,
        targetLiveOffsetUs: Long
    ): Boolean = delegate.shouldStartPlayback(timeline, mediaPeriodId, bufferedDurationUs, playbackSpeed, rebuffering, targetLiveOffsetUs)

    override fun shouldStartPlayback(bufferedDurationUs: Long, playbackSpeed: Float, rebuffering: Boolean, targetLiveOffsetUs: Long): Boolean = delegate.shouldStartPlayback(bufferedDurationUs, playbackSpeed, rebuffering, targetLiveOffsetUs)

    fun disablePreloadingOfCurrentTrack() {
        preloadingEnabled = false
    }

    companion object {
        const val TAG = "LoadController"
    }
}
