/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.diagnostics

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import com.google.android.material.bottomsheet.BottomSheetBehavior
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.function.BooleanSupplier
import java.util.function.Supplier
import org.json.JSONObject
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.R
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.ui.MainPlayerUi
import org.schabi.newpipe.profiles.ProfileManager

/** Explicit debug capture for inline VOD/live playback; inactive unless the user arms it. */
object InlinePlaybackDiagnostics {
    private const val ARM_TIMEOUT_MS = 120_000L
    private val handler = Handler(Looper.getMainLooper())
    private val samplers = mutableListOf<WeakReference<Sampler>>()

    @Volatile private var session: Session? = null

    @JvmStatic
    fun isAvailable(): Boolean = BuildConfig.DEBUG

    fun startCapture(context: Context, extended: Boolean = false): Boolean {
        if (!isAvailable()) return false
        clear()
        val environment = JSONObject()
            .put("appVersion", BuildConfig.VERSION_NAME)
            .put("versionCode", BuildConfig.VERSION_CODE)
            .put("sdk", Build.VERSION.SDK_INT)
            .put("manufacturer", Build.MANUFACTURER.take(80))
            .put("model", Build.MODEL.take(80))
        val current = Session(
            ProfileManager.getActiveProfileId(context),
            SystemClock.elapsedRealtime(),
            environment.toString(),
            extended
        )
        session = current
        handler.postAtTime(
            {
                if (session === current && current.trace == null && current.armedState == "armed") {
                    current.armedState = "expired"
                    liveSamplers().forEach { it.stop(InlinePlaybackTrace.End.CAPTURE_FAILED) }
                }
            },
            current.token,
            SystemClock.uptimeMillis() + ARM_TIMEOUT_MS
        )
        liveSamplers().forEach { it.probe() }
        return true
    }

    fun clear() {
        val current = session
        session = null
        if (current != null) {
            handler.removeCallbacksAndMessages(current.token)
            liveSamplers().forEach { it.stop(InlinePlaybackTrace.End.CLEARED) }
        }
    }

    fun report(): String? {
        val current = session ?: return null
        val report = current.trace?.json() ?: JSONObject().put("state", current.armedState)
        return report
            .put("diagnostic", "inline-playback-performance")
            .put("formatVersion", 1)
            .put("environment", JSONObject(current.environment))
            .toString(2)
    }

    @JvmStatic
    fun observe(fragment: Fragment, root: View, player: Supplier<Player?>, commentsVisible: BooleanSupplier) {
        if (!isAvailable()) return
        val sampler = Sampler(root, fragment.viewLifecycleOwner.lifecycle, player, commentsVisible)
        samplers += WeakReference(sampler)
        fragment.viewLifecycleOwner.lifecycle.addObserver(sampler)
    }

    private fun liveSamplers(): List<Sampler> {
        samplers.removeAll { it.get() == null }
        return samplers.mapNotNull { it.get() }
    }

    private class Session(val profile: String, val armedAt: Long, val environment: String, val extended: Boolean) {
        val token = Any()
        val pendingMainAt = AtomicLong()

        @Volatile var trace: InlinePlaybackTrace? = null

        @Volatile var armedState = "armed"
    }

    private class Sampler(
        private var root: View?,
        private val lifecycle: Lifecycle,
        private var playerProvider: Supplier<Player?>?,
        private var commentsProvider: BooleanSupplier?
    ) : DefaultLifecycleObserver {
        private var owned: Session? = null
        private var engine: ExoPlayer? = null
        private var itemIdentity: String? = null
        private var worker: ScheduledExecutorService? = null
        private var probedEngine: ExoPlayer? = null
        private var probedItem: String? = null
        private var probedFrames = -1
        private var refreshRateHz = 60f
        private val probeTask = Runnable { probe() }
        private val sampleTask = object : Runnable {
            override fun run() {
                val current = owned ?: return
                if (current.trace?.isRecording() != true) {
                    stop(InlinePlaybackTrace.End.COMPLETED)
                    return
                }
                try {
                    if (!stillCurrent(current)) return
                    sample(current)
                    handler.postAtTime(this, current.token, SystemClock.uptimeMillis() + 1_000)
                } catch (_: Exception) {
                    stop(InlinePlaybackTrace.End.CAPTURE_FAILED)
                }
            }
        }
        private val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                val current = owned ?: return
                if (current.trace?.isRecording() != true) return
                current.trace?.frame(SystemClock.elapsedRealtime(), frameTimeNanos, refreshRateHz)
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
        private val analytics = object : AnalyticsListener {
            override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) = event(InlinePlaybackTrace.Event.STATE, state)
            override fun onIsLoadingChanged(eventTime: AnalyticsListener.EventTime, isLoading: Boolean) = event(InlinePlaybackTrace.Event.LOADING, if (isLoading) 1 else 0)
            override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) = event(InlinePlaybackTrace.Event.FIRST_FRAME)
            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) = event(InlinePlaybackTrace.Event.DROPPED_VIDEO, droppedFrames)
            override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) = event(InlinePlaybackTrace.Event.PLAYER_ERROR, error.errorCode)
            override fun onVideoCodecError(eventTime: AnalyticsListener.EventTime, videoCodecError: Exception) = event(InlinePlaybackTrace.Event.VIDEO_CODEC_ERROR)
            override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) {
                recordTransfer(loadEventInfo, mediaLoadData, 0)
            }

            private fun recordTransfer(info: LoadEventInfo, data: MediaLoadData, status: Int) {
                val current = owned ?: return
                if (!current.extended) return
                current.trace?.transfer(
                    SystemClock.elapsedRealtime(),
                    data.trackType,
                    info.dataSpec.position,
                    info.dataSpec.length,
                    info.bytesLoaded,
                    info.loadDurationMs,
                    status
                )
            }

            override fun onLoadError(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData,
                error: IOException,
                wasCanceled: Boolean
            ) {
                val status = generateSequence(error as Throwable) { it.cause }.take(8)
                    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode ?: 0
                recordTransfer(loadEventInfo, mediaLoadData, if (status == 0) -1 else status)
                event(InlinePlaybackTrace.Event.LOAD_ERROR, status)
            }
        }

        fun probe() {
            try {
                probeForPlayback()
            } catch (_: Exception) {
                session?.armedState = "capture_failed"
                stop(InlinePlaybackTrace.End.CAPTURE_FAILED)
            }
        }

        private fun probeForPlayback() {
            stopProbe()
            val current = session
            val view = root
            if (current == null || view == null || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || current.trace != null || current.armedState != "armed") {
                clearProbedPlayback()
                return
            }
            if (ProfileManager.getActiveProfileId(view.context) != current.profile) {
                current.armedState = "profile_changed"
                clearProbedPlayback()
                return
            }
            if (SystemClock.elapsedRealtime() - current.armedAt >= ARM_TIMEOUT_MS) {
                current.armedState = "expired"
                clearProbedPlayback()
                return
            }
            val player = playerProvider?.get()
            val candidate = player?.getExoPlayer()
            val counters = candidate?.videoDecoderCounters
            counters?.ensureUpdated()
            val rendered = counters?.renderedOutputBufferCount ?: 0
            val key = player?.let(::identity)
            val advanced = candidate === probedEngine && key != null && key == probedItem && rendered > probedFrames
            if (player != null && candidate != null && advanced && candidate.isPlaying && eligible(view, player)) {
                begin(current, player, candidate)
            } else {
                probedEngine = candidate
                probedItem = key
                probedFrames = rendered
                handler.postDelayed(probeTask, 250)
            }
        }

        fun stopProbe() {
            handler.removeCallbacks(probeTask)
        }

        private fun clearProbedPlayback() {
            probedEngine = null
            probedItem = null
            probedFrames = -1
        }

        private fun begin(current: Session, player: Player, candidate: ExoPlayer) {
            val view = root ?: return
            handler.removeCallbacksAndMessages(current.token)
            owned = current
            engine = candidate
            itemIdentity = identity(player)
            clearProbedPlayback()
            refreshRateHz = view.display?.refreshRate ?: 60f
            val trace = InlinePlaybackTrace(SystemClock.elapsedRealtime(), if (current.extended) 90_000 else 30_000)
            current.trace = trace
            val pendingMainAt = current.pendingMainAt
            candidate.addAnalyticsListener(analytics)
            sample(current)
            Choreographer.getInstance().postFrameCallback(frameCallback)
            handler.postAtTime(sampleTask, current.token, SystemClock.uptimeMillis() + 1_000)
            worker = Executors.newSingleThreadScheduledExecutor { task ->
                Thread(task, "Inline playback capture").apply { isDaemon = true }
            }.also { executor ->
                executor.scheduleAtFixedRate(
                    {
                        val now = SystemClock.elapsedRealtime()
                        if (now - trace.startedAtMs >= trace.durationMs) {
                            trace.finish(InlinePlaybackTrace.End.COMPLETED, now, pendingMainAt.get())
                            executor.shutdown()
                            handler.post { if (owned === current) stop(InlinePlaybackTrace.End.COMPLETED) }
                        } else if (trace.isRecording() && pendingMainAt.compareAndSet(0, now)) {
                            handler.postAtTime(
                                {
                                    if (owned === current) {
                                        val postedAt = pendingMainAt.getAndSet(0)
                                        if (postedAt > 0) trace.mainResponse(SystemClock.elapsedRealtime(), postedAt)
                                    }
                                },
                                current.token,
                                SystemClock.uptimeMillis()
                            )
                        }
                    },
                    0,
                    100,
                    TimeUnit.MILLISECONDS
                )
            }
        }

        private fun eligible(view: View, player: Player): Boolean {
            if (!view.isAttachedToWindow || !view.isShown || !player.videoPlayerSelected() || player.isAudioOnly) return false
            val ui = player.UIs().get(MainPlayerUi::class.java).orElse(null) ?: return false
            if (ui.isFullscreen) return false
            val holder = view.rootView.findViewById<View>(R.id.fragment_player_holder) ?: return false
            return runCatching { BottomSheetBehavior.from(holder).state == BottomSheetBehavior.STATE_EXPANDED }.getOrDefault(false)
        }

        private fun stillCurrent(current: Session): Boolean {
            val view = root
            val player = playerProvider?.get()
            val reason = when {
                session !== current || view == null || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) -> InlinePlaybackTrace.End.VIEW_LEFT
                ProfileManager.getActiveProfileId(view.context) != current.profile -> InlinePlaybackTrace.End.PROFILE_CHANGED
                player == null || player.getExoPlayer() !== engine || identity(player) != itemIdentity -> InlinePlaybackTrace.End.PLAYER_CHANGED
                !eligible(view, player) -> InlinePlaybackTrace.End.VIEW_LEFT
                else -> null
            }
            if (reason != null) stop(reason)
            return reason == null
        }

        private fun identity(player: Player): String? = player.currentItem?.let { it.serviceId.toString() + ":" + it.url }

        private fun sample(current: Session) {
            val value = engine ?: return
            refreshRateHz = root?.display?.refreshRate ?: refreshRateHz
            val counters = value.videoDecoderCounters
            counters?.ensureUpdated()
            current.trace?.sample(
                SystemClock.elapsedRealtime(),
                InlinePlaybackTrace.Playback(
                    value.playbackState,
                    value.playWhenReady,
                    value.isPlaying,
                    value.isLoading,
                    value.currentPosition,
                    value.bufferedPosition,
                    value.totalBufferedDuration,
                    counters?.renderedOutputBufferCount ?: -1,
                    counters?.droppedBufferCount ?: -1,
                    commentsProvider?.asBoolean ?: false,
                    refreshRateHz,
                    when {
                        !value.isCurrentMediaItemLive -> InlinePlaybackTrace.Mode.VOD
                        playerProvider?.get()?.isNormalLive() == true -> InlinePlaybackTrace.Mode.NORMAL_LIVE
                        else -> InlinePlaybackTrace.Mode.FULL_LIVE
                    },
                    when (value.videoFormat?.sampleMimeType) {
                        "video/avc" -> InlinePlaybackTrace.Codec.AVC
                        "video/av01" -> InlinePlaybackTrace.Codec.AV1
                        "video/x-vnd.on2.vp9" -> InlinePlaybackTrace.Codec.VP9
                        else -> InlinePlaybackTrace.Codec.OTHER
                    },
                    value.videoFormat?.height ?: 0,
                    value.playbackParameters.speed,
                    value.duration.coerceAtLeast(0),
                    value.currentLiveOffset.coerceAtLeast(0)
                )
            )
        }

        private fun event(type: InlinePlaybackTrace.Event, value: Int = 0) {
            owned?.trace?.event(SystemClock.elapsedRealtime(), type, value)
        }

        fun stop(reason: InlinePlaybackTrace.End) {
            stopProbe()
            clearProbedPlayback()
            val current = owned ?: return
            owned = null
            current.trace?.finish(reason, SystemClock.elapsedRealtime(), current.pendingMainAt.getAndSet(0))
            handler.removeCallbacksAndMessages(current.token)
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            engine?.removeAnalyticsListener(analytics)
            engine = null
            itemIdentity = null
            worker?.shutdownNow()
            worker = null
        }

        override fun onResume(owner: LifecycleOwner) = probe()
        override fun onPause(owner: LifecycleOwner) = stop(InlinePlaybackTrace.End.VIEW_LEFT)
        override fun onDestroy(owner: LifecycleOwner) {
            stop(InlinePlaybackTrace.End.VIEW_LEFT)
            root = null
            playerProvider = null
            commentsProvider = null
            lifecycle.removeObserver(this)
            samplers.removeAll { it.get() == null || it.get() === this }
        }
    }
}
