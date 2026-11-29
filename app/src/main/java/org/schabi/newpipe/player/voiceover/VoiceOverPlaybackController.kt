/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.voiceover

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Plays a completed voice translation alongside the existing video engine. It never changes the
 * primary's source, tracks, captions, playback intent or volume. The owner composes [originalGain]
 * with its current mute/focus/fade gain and supplies that unattenuated gain through [setBaseVolume].
 *
 * The service owner must [stop] on every logical queue-item/profile change and disable primary
 * silence skipping/tunneling while active. [attach] preserves the translation across engine
 * recovery and UI changes. All public calls belong to the main thread.
 *
 * Media3 1.11.1 CompositionPlayer has a shared mixer but no runtime speed/track/queue commands or
 * TextRenderer. A separate audio player preserves those existing primary-player capabilities.
 */
class VoiceOverPlaybackController internal constructor(
    private val audioPlayerFactory: () -> ExoPlayer,
    onStateChanged: (VoiceOverPlaybackState) -> Unit,
    onOriginalGainChanged: (Float) -> Unit,
    private val handler: Handler = Handler(Looper.getMainLooper())
) {
    constructor(
        context: Context,
        onStateChanged: (VoiceOverPlaybackState) -> Unit,
        onOriginalGainChanged: (Float) -> Unit
    ) : this(
        { createAudioPlayer(context.applicationContext) },
        onStateChanged,
        onOriginalGainChanged
    )

    private val session = VoiceOverPlaybackSession(onOriginalGainChanged, onStateChanged)
    private var primary: ExoPlayer? = null
    private var primaryListener: Player.Listener? = null
    private var generation = 0L
    private var released = false
    private val refreshCallback = Runnable { refresh() }
    private val driftCallback = Runnable { refresh() }

    val state: VoiceOverPlaybackState get() = session.state
    val isActive: Boolean get() = session.isActive
    val originalGain: Float get() = session.originalGain

    fun attach(player: ExoPlayer?) {
        checkMainThread()
        if (released || primary === player) return
        require(player == null || player.applicationLooper == Looper.getMainLooper())
        primaryListener?.let { primary?.removeListener(it) }
        primary = player
        primaryListener = player?.let { engine ->
            object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    if (primary === engine) refresh(events.contains(Player.EVENT_POSITION_DISCONTINUITY))
                }
            }.also(engine::addListener)
        }
        refresh(forceSeek = true)
    }

    fun start(audioUrl: String) {
        checkMainThread()
        if (released) return
        stop()
        if (!isHttpsAudioUrl(audioUrl)) {
            session.fail()
            return
        }
        val token = generation
        try {
            val output = Media3VoiceOverOutput(audioPlayerFactory()) {
                if (!released && token == generation) {
                    handler.removeCallbacks(refreshCallback)
                    handler.post(refreshCallback)
                }
            }
            session.start(output, audioUrl, primarySnapshot())
            refresh()
        } catch (_: RuntimeException) {
            // A voice decoder/source failure must not stop otherwise playable video.
            fail()
        }
    }

    fun setBaseVolume(value: Float) {
        checkMainThread()
        if (!released) session.setBaseVolume(value)
    }

    fun stop() {
        checkMainThread()
        generation++
        handler.removeCallbacks(refreshCallback)
        handler.removeCallbacks(driftCallback)
        session.stop()
    }

    fun release() {
        checkMainThread()
        if (released) return
        primaryListener?.let { primary?.removeListener(it) }
        primaryListener = null
        primary = null
        released = true
        stop()
    }

    private fun refresh(forceSeek: Boolean = false) {
        if (released) return
        handler.removeCallbacks(driftCallback)
        try {
            session.synchronize(primarySnapshot(), SystemClock.uptimeMillis(), forceSeek)
        } catch (_: RuntimeException) {
            fail()
        }
        if (session.isActive && primary != null) handler.postDelayed(driftCallback, DRIFT_CHECK_INTERVAL_MS)
    }

    private fun fail() {
        generation++
        handler.removeCallbacks(refreshCallback)
        handler.removeCallbacks(driftCallback)
        session.fail()
    }

    private fun primarySnapshot(): VoiceOverPrimaryState? = primary?.let {
        VoiceOverPrimaryState(
            it.contentPosition,
            engineState(it),
            it.isPlaying,
            VoiceOverRate(it.playbackParameters.speed, it.playbackParameters.pitch),
            it.isPlayingAd
        )
    }

    private fun checkMainThread() {
        check(Looper.myLooper() == Looper.getMainLooper()) { "Voice playback belongs to the main thread" }
    }

    companion object {
        private const val DRIFT_CHECK_INTERVAL_MS = 250L

        internal fun isHttpsAudioUrl(value: String): Boolean = try {
            val uri = URI(value)
            uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: java.net.URISyntaxException) {
            false
        }

        internal fun createAudioPlayer(context: Context, dataSourceFactory: DataSource.Factory? = null): ExoPlayer {
            // A separate client deliberately has no source-service cookies, auth or interceptors.
            val dataSource = dataSourceFactory ?: OkHttpDataSource.Factory(
                VoiceOverHttpClient.builder(context)
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(15, TimeUnit.SECONDS)
                    .build()
            ).setUserAgent("WizeStream")
            val mediaSourceFactory = ProgressiveMediaSource.Factory(
                dataSource,
                DefaultExtractorsFactory().setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)
            )
            val selector = DefaultTrackSelector(context).apply {
                setParameters(
                    buildUponParameters()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                )
            }
            return ExoPlayer.Builder(context)
                .setMediaSourceFactory(mediaSourceFactory)
                .setTrackSelector(selector)
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                    false
                )
                .setHandleAudioBecomingNoisy(false)
                .setSeekParameters(SeekParameters.EXACT)
                .setUsePlatformDiagnostics(false)
                .build().apply { skipSilenceEnabled = false }
        }

        private fun engineState(player: Player): VoiceOverEngineState = when {
            player.playerError != null -> VoiceOverEngineState.FAILED
            player.playbackState == Player.STATE_READY -> VoiceOverEngineState.READY
            player.playbackState == Player.STATE_BUFFERING -> VoiceOverEngineState.BUFFERING
            player.playbackState == Player.STATE_ENDED -> VoiceOverEngineState.ENDED
            else -> VoiceOverEngineState.IDLE
        }
    }

    private class Media3VoiceOverOutput(
        private val player: ExoPlayer,
        onChanged: () -> Unit
    ) : VoiceOverAudioOutput {
        private val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = onChanged()
        }

        init {
            player.addListener(listener)
        }

        override val positionMs: Long get() = player.currentPosition
        override val durationMs: Long? get() = player.duration.takeIf { it >= 0 }
        override val state: VoiceOverEngineState get() = engineState(player)
        override var playWhenReady: Boolean
            get() = player.playWhenReady
            set(value) {
                if (player.playWhenReady != value) player.playWhenReady = value
            }
        override var rate: VoiceOverRate
            get() = VoiceOverRate(player.playbackParameters.speed, player.playbackParameters.pitch)
            set(value) {
                if (rate != value) player.playbackParameters = PlaybackParameters(value.speed, value.pitch)
            }
        override var volume: Float
            get() = player.volume
            set(value) {
                if (player.volume != value) player.volume = value
            }

        override fun prepare(audioUrl: String, positionMs: Long) {
            player.setMediaItem(MediaItem.fromUri(audioUrl), positionMs)
            player.prepare()
        }

        override fun seekTo(positionMs: Long) = player.seekTo(positionMs)

        override fun release() {
            player.removeListener(listener)
            player.release()
        }
    }
}
