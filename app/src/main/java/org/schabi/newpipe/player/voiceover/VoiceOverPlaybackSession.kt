/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.voiceover

import kotlin.math.abs

enum class VoiceOverPlaybackState {
    IDLE,
    PREPARING,
    PLAYING,
    PAUSED,
    BUFFERING,
    ENDED,
    FAILED
}

internal enum class VoiceOverEngineState { IDLE, BUFFERING, READY, ENDED, FAILED }

internal data class VoiceOverRate(val speed: Float = 1f, val pitch: Float = 1f)

internal data class VoiceOverPrimaryState(
    val positionMs: Long,
    val state: VoiceOverEngineState,
    val isPlaying: Boolean,
    val rate: VoiceOverRate = VoiceOverRate(),
    val isPlayingAd: Boolean = false
)

/** Only the companion is mutable here. The primary's media, playback and volume stay with its owner. */
internal interface VoiceOverAudioOutput {
    val positionMs: Long
    val durationMs: Long?
    val state: VoiceOverEngineState
    var playWhenReady: Boolean
    var rate: VoiceOverRate
    var volume: Float
    fun prepare(audioUrl: String, positionMs: Long)
    fun seekTo(positionMs: Long)
    fun release()
}

/** Deterministic synchronization policy; all calls and callbacks belong to the player's application thread. */
internal class VoiceOverPlaybackSession(
    private val onOriginalGainChanged: (Float) -> Unit,
    private val onStateChanged: (VoiceOverPlaybackState) -> Unit
) {
    var state = VoiceOverPlaybackState.IDLE
        private set
    var originalGain = 1f
        private set
    val isActive: Boolean get() = audio != null

    private var audio: VoiceOverAudioOutput? = null
    private var baseVolume = 1f
    private var audible = false
    private var needsAlignment = true
    private var pendingDiscontinuity = false
    private var hasBeenReady = false
    private var lastCorrectionMs: Long? = null

    fun start(output: VoiceOverAudioOutput, audioUrl: String, primary: VoiceOverPrimaryState?) {
        stop()
        audio = output
        needsAlignment = true
        pendingDiscontinuity = false
        hasBeenReady = false
        lastCorrectionMs = null
        output.volume = 0f
        output.playWhenReady = false
        output.rate = primary?.rate ?: VoiceOverRate()
        setState(VoiceOverPlaybackState.PREPARING)
        output.prepare(audioUrl, primary?.positionMs?.coerceAtLeast(0) ?: 0)
    }

    fun setBaseVolume(value: Float) {
        baseVolume = if (value.isFinite()) value.coerceIn(0f, 1f) else 0f
        audio?.volume = if (audible) baseVolume * VOICE_AUDIO_GAIN else 0f
    }

    fun synchronize(primary: VoiceOverPrimaryState?, nowMs: Long, forceSeek: Boolean = false) {
        val output = audio ?: return
        if (output.state == VoiceOverEngineState.FAILED) {
            fail()
            return
        }
        if (forceSeek) {
            needsAlignment = true
            pendingDiscontinuity = true
        }
        if (primary == null || primary.state != VoiceOverEngineState.READY || primary.isPlayingAd) {
            needsAlignment = true
            silence(output)
            setState(
                if (primary?.state == VoiceOverEngineState.ENDED) VoiceOverPlaybackState.ENDED else VoiceOverPlaybackState.BUFFERING
            )
            return
        }

        output.rate = primary.rate
        val position = primary.positionMs.coerceAtLeast(0)
        val duration = output.durationMs
        if (duration != null && position >= duration) {
            silence(output)
            needsAlignment = true
            setState(VoiceOverPlaybackState.ENDED)
            return
        }

        if (output.state == VoiceOverEngineState.ENDED && !needsAlignment) {
            silence(output)
            setState(VoiceOverPlaybackState.ENDED)
            return
        }
        if (output.state != VoiceOverEngineState.READY && output.state != VoiceOverEngineState.ENDED) {
            needsAlignment = true
            silence(output)
            setState(if (hasBeenReady) VoiceOverPlaybackState.BUFFERING else VoiceOverPlaybackState.PREPARING)
            return
        }

        hasBeenReady = true
        val drift = abs(position - output.positionMs)
        val correctionDue = lastCorrectionMs?.let { nowMs - it >= MIN_CORRECTION_INTERVAL_MS } ?: true
        if (drift > MAX_DRIFT_MS && correctionDue ||
            pendingDiscontinuity && drift > ALIGNMENT_TOLERANCE_MS ||
            output.state == VoiceOverEngineState.ENDED
        ) {
            // Pause before a seek so a buffering companion never speaks from the old position.
            silence(output)
            lastCorrectionMs = nowMs
            output.seekTo(position)
        }
        needsAlignment = false
        pendingDiscontinuity = false

        if (output.state != VoiceOverEngineState.READY || abs(position - output.positionMs) > MAX_DRIFT_MS) {
            silence(output)
            setState(VoiceOverPlaybackState.BUFFERING)
            return
        }

        audible = primary.isPlaying
        output.volume = if (audible) baseVolume * VOICE_AUDIO_GAIN else 0f
        output.playWhenReady = audible
        setOriginalGain(if (audible) ORIGINAL_AUDIO_GAIN else 1f)
        setState(if (audible) VoiceOverPlaybackState.PLAYING else VoiceOverPlaybackState.PAUSED)
    }

    fun stop() {
        val previous = audio
        audio = null
        audible = false
        needsAlignment = true
        pendingDiscontinuity = false
        lastCorrectionMs = null
        try {
            if (previous != null) {
                previous.volume = 0f
                previous.playWhenReady = false
                previous.release()
            }
        } finally {
            setOriginalGain(1f)
            setState(VoiceOverPlaybackState.IDLE)
        }
    }

    fun fail() {
        stop()
        setState(VoiceOverPlaybackState.FAILED)
    }

    private fun silence(output: VoiceOverAudioOutput) {
        audible = false
        output.volume = 0f
        output.playWhenReady = false
        setOriginalGain(1f)
    }

    private fun setOriginalGain(value: Float) {
        if (originalGain == value) return
        originalGain = value
        onOriginalGainChanged(value)
    }

    private fun setState(value: VoiceOverPlaybackState) {
        if (state == value) return
        state = value
        onStateChanged(value)
    }

    companion object {
        const val ORIGINAL_AUDIO_GAIN = 0.15f
        const val VOICE_AUDIO_GAIN = 0.85f
        const val MAX_DRIFT_MS = 150L
        const val ALIGNMENT_TOLERANCE_MS = 30L
        const val MIN_CORRECTION_INTERVAL_MS = 1000L
    }
}
