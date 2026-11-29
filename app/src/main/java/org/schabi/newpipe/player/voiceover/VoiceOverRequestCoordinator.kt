/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.voiceover

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class VoiceOverPhase {
    IDLE,
    STARTING,
    QUEUED,
    TRANSLATING,
    PREPARING,
    PLAYING,
    PAUSED,
    BUFFERING,
    ENDED,
    NEEDS_AUDIO_UPLOAD,
    NEEDS_LOGIN,
    FAILED
}

data class VoiceOverState(
    val phase: VoiceOverPhase = VoiceOverPhase.IDLE,
    val request: VoiceOverRequest? = null,
    val estimatedRemainingSeconds: Long? = null,
    val failure: String? = null
) {
    val isRequesting: Boolean get() = phase in setOf(VoiceOverPhase.STARTING, VoiceOverPhase.QUEUED, VoiceOverPhase.TRANSLATING)
    val hasSession: Boolean get() = phase != VoiceOverPhase.IDLE
}

/**
 * Request ownership follows a queue occurrence, not a URL or UI. Every mutation runs on the
 * player's main dispatcher. The generation guard also rejects providers that finish after cancel.
 */
internal class VoiceOverRequestCoordinator(
    private val scope: CoroutineScope,
    private val provider: VoiceOverProvider,
    private val startAudio: (String) -> Unit,
    private val stopAudio: () -> Unit,
    private val onPlaybackModeChanged: () -> Unit,
    private val onStateChanged: () -> Unit,
    private val isCurrent: (String, Any) -> Boolean = { _, _ -> true }
) {
    private var profileId: String? = null
    private var occurrence: Any? = null
    private var generation = 0L
    private var job: Job? = null
    private val mutableState = MutableStateFlow(VoiceOverState())
    val state = mutableState.asStateFlow()
    var isPlaybackActive = false
        private set

    fun bind(profile: String, item: Any?) {
        if (profileId != profile || occurrence !== item) {
            stop()
            profileId = profile
            occurrence = item
        }
    }

    fun matches(profile: String, item: Any): Boolean = profileId == profile && occurrence === item

    fun start(profile: String, item: Any, request: VoiceOverRequest): Boolean {
        if (!matches(profile, item)) return false
        stop()
        val token = generation
        update(VoiceOverState(VoiceOverPhase.STARTING, request))
        job = scope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                provider.translate(request) { progress ->
                    if (token == generation && state.value.isRequesting && isCurrent(profile, item)) {
                        update(
                            VoiceOverState(
                                VoiceOverPhase.valueOf(progress.phase.name),
                                request,
                                progress.estimatedRemainingSeconds
                            )
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                VoiceOverResult.Failure("network_error", retryable = true)
            }
            if (token != generation || !matches(profile, item)) return@launch
            if (!isCurrent(profile, item)) {
                stop()
                return@launch
            }
            job = null
            when (result) {
                is VoiceOverResult.Success -> {
                    isPlaybackActive = true
                    update(VoiceOverState(VoiceOverPhase.PREPARING, request))
                    onPlaybackModeChanged()
                    startAudio(result.audioUrl)
                }

                VoiceOverResult.NeedsAudioUpload -> update(VoiceOverState(VoiceOverPhase.NEEDS_AUDIO_UPLOAD, request))

                VoiceOverResult.NeedsLogin -> update(VoiceOverState(VoiceOverPhase.NEEDS_LOGIN, request))

                is VoiceOverResult.Unsupported -> update(VoiceOverState(VoiceOverPhase.FAILED, request, failure = result.reason))

                is VoiceOverResult.Failure -> update(VoiceOverState(VoiceOverPhase.FAILED, request, failure = result.reason))
            }
        }
        job?.start()
        return true
    }

    fun onPlaybackState(playbackState: VoiceOverPlaybackState) {
        // Starting the companion replaces its previous source through an intermediate IDLE.
        if (!isPlaybackActive || playbackState == VoiceOverPlaybackState.IDLE) return
        if (playbackState == VoiceOverPlaybackState.FAILED) {
            isPlaybackActive = false
            update(state.value.copy(phase = VoiceOverPhase.FAILED, failure = "audio_playback_error"))
            onPlaybackModeChanged()
        } else {
            update(state.value.copy(phase = VoiceOverPhase.valueOf(playbackState.name)))
        }
    }

    fun stop() {
        generation++
        job?.cancel()
        job = null
        val wasActive = isPlaybackActive
        isPlaybackActive = false
        stopAudio()
        update(VoiceOverState())
        if (wasActive) onPlaybackModeChanged()
    }

    private fun update(value: VoiceOverState) {
        if (mutableState.value == value) return
        mutableState.value = value
        onStateChanged()
    }
}
