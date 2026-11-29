/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.voiceover

/** The caller must establish that the current item is a public, finite YouTube video. */
data class VoiceOverRequest(
    val videoId: String,
    val durationSeconds: Long,
    val sourceLanguage: String,
    val targetLanguage: String
)

data class VoiceOverProgress(
    val phase: Phase,
    val estimatedRemainingSeconds: Long? = null
) {
    enum class Phase { STARTING, QUEUED, TRANSLATING }
}

sealed interface VoiceOverResult {
    data class Success(val audioUrl: String) : VoiceOverResult
    data object NeedsAudioUpload : VoiceOverResult
    data object NeedsLogin : VoiceOverResult
    data class Unsupported(val reason: String) : VoiceOverResult
    data class Failure(val reason: String, val retryable: Boolean = false) : VoiceOverResult
}

interface VoiceOverProvider {
    /** Cancellation stops the pending HTTP call or polling delay and is never converted to failure. */
    suspend fun translate(
        request: VoiceOverRequest,
        onProgress: (VoiceOverProgress) -> Unit = {}
    ): VoiceOverResult
}
