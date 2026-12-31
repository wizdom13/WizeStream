/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import androidx.media3.common.C

/** Bounds early URL refreshes when a live media segment is repeatedly rejected. */
internal class LiveMedia403RecoveryPolicy {
    private data class Failure(
        val mediaStartMs: Long,
        val firstAtMs: Long,
        val lastAtMs: Long,
        val count: Int
    )

    private var currentKey: String? = null
    private val failures = mutableMapOf<Int, Failure>()
    private var refreshesWithoutStablePlayback = 0
    private var lastRefreshAtMs = Long.MIN_VALUE
    private var healthySinceMs: Long? = null

    fun onRejectedSegment(
        key: String,
        trackType: Int,
        mediaStartMs: Long,
        nowMs: Long,
        fullLiveBufferMs: Long = C.TIME_UNSET,
        playbackSpeed: Float = 1f
    ): Boolean {
        select(key)
        healthySinceMs = null
        val previous = failures[trackType]
        val failure = if (previous == null || previous.mediaStartMs != mediaStartMs ||
            nowMs < previous.lastAtMs || nowMs - previous.firstAtMs > ERROR_WINDOW_MS
        ) {
            Failure(mediaStartMs, nowMs, nowMs, 1)
        } else {
            previous.copy(lastAtMs = nowMs, count = previous.count + 1)
        }
        failures[trackType] = failure
        // Both tracks failing their first retry for the same segment is a stronger
        // signal than one transient rejection. Start refreshing while still buffered.
        val otherTrack = when (trackType) {
            C.TRACK_TYPE_AUDIO -> C.TRACK_TYPE_VIDEO
            C.TRACK_TYPE_VIDEO -> C.TRACK_TYPE_AUDIO
            else -> null
        }
        val other = otherTrack?.let { failures[it] }
        val paired = failure.count >= 2 && other != null && other.count >= 2 &&
            other.mediaStartMs == mediaStartMs && nowMs >= other.lastAtMs &&
            nowMs - other.firstAtMs <= ERROR_WINDOW_MS
        val repeated = failure.count >= MIN_ERRORS && nowMs - failure.firstAtMs >= MIN_ERROR_SPAN_MS
        // One failed audio retry at the Full live edge can leave less time than
        // the backoff before the next attempt. Keep normal live on the usual policy.
        // Media3 reports buffered media time. The retry budget is in wall time.
        val rate = playbackSpeed.takeIf { it.isFinite() && it > 0f } ?: 1f
        val urgent = fullLiveBufferMs >= 0L && fullLiveBufferMs <= LOW_BUFFER_MS * rate
        val urgentAudio = urgent && trackType == C.TRACK_TYPE_AUDIO && failure.count >= 2 &&
            nowMs > failure.firstAtMs
        // At the edge, both tracks can reject the same segment within milliseconds.
        // Waiting for a second rejection costs most of the remaining playable buffer.
        val urgentPair = urgent && other != null && other.mediaStartMs == mediaStartMs &&
            nowMs - other.lastAtMs in 0L..250L
        if ((!paired && !repeated && !urgentAudio && !urgentPair) ||
            refreshesWithoutStablePlayback >= MAX_EARLY_REFRESHES ||
            (lastRefreshAtMs != Long.MIN_VALUE && nowMs - lastRefreshAtMs < REFRESH_COOLDOWN_MS)
        ) {
            return false
        }

        failures.clear()
        lastRefreshAtMs = nowMs
        refreshesWithoutStablePlayback++
        return true
    }

    fun onLoadedSegment(
        key: String,
        trackType: Int,
        mediaStartMs: Long,
        nowMs: Long,
        isReady: Boolean = true
    ) {
        select(key)
        if (failures[trackType]?.mediaStartMs == mediaStartMs) failures.remove(trackType)
        if (!isReady) {
            healthySinceMs = null
            return
        }
        val healthySince = healthySinceMs
        if (healthySince == null) {
            healthySinceMs = nowMs
        } else if (nowMs - healthySince >= STABLE_PLAYBACK_MS) {
            refreshesWithoutStablePlayback = 0
        }
    }

    fun clearFailureWindow() {
        failures.clear()
        healthySinceMs = null
    }

    fun reset() {
        currentKey = null
        failures.clear()
        refreshesWithoutStablePlayback = 0
        lastRefreshAtMs = Long.MIN_VALUE
        healthySinceMs = null
    }

    private fun select(key: String) {
        if (key != currentKey) {
            reset()
            currentKey = key
        }
    }

    private companion object {
        const val LOW_BUFFER_MS = 2_000L
        const val MIN_ERRORS = 3
        const val MIN_ERROR_SPAN_MS = 500L
        const val ERROR_WINDOW_MS = 5_000L
        const val REFRESH_COOLDOWN_MS = 15_000L
        const val STABLE_PLAYBACK_MS = 30_000L
        const val MAX_EARLY_REFRESHES = 2
    }
}
