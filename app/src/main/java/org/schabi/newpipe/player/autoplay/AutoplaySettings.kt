/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.autoplay

import android.content.Context
import androidx.preference.PreferenceManager
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/** Playback preferences are independent of the profile-local recommendation model. */
internal data class AutoplaySettings(
    val mode: Mode = Mode.AUTOMATIC,
    val durationLimit: Long = SIMILAR_DURATION,
    val skipFailed: Boolean = true,
    val avoidWatched: Boolean = true,
    val avoidRepeated: Boolean = true
) {
    enum class Mode {
        AUTOMATIC,
        RELATED,
        PERSONALIZED,
        MUSIC,
        SAME_CHANNEL
    }

    fun allowsDuration(current: Long, next: Long): Boolean = when {
        durationLimit == NO_LIMIT -> true
        durationLimit == SIMILAR_DURATION -> AutoplayCandidates.durationAllowed(current, next)
        else -> next in 1..durationLimit
    }

    fun allowsMode(source: StreamInfo, candidate: StreamInfoItem): Boolean = when (mode) {
        Mode.MUSIC -> MusicAutoplayPolicy.eligible(source, candidate, requireMusicEvidence = true)
        Mode.SAME_CHANNEL -> !source.uploaderUrl.isNullOrBlank() && source.uploaderUrl == candidate.uploaderUrl
        else -> true
    }

    fun permitsPersonalization(): Boolean = mode == Mode.AUTOMATIC || mode == Mode.PERSONALIZED

    companion object {
        const val SIMILAR_DURATION = -1L
        const val NO_LIMIT = 0L

        fun read(context: Context): AutoplaySettings {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            val mode = prefs.getString("autoplay_candidate_mode", "AUTOMATIC")
                ?.let { value -> Mode.entries.firstOrNull { it.name == value } } ?: Mode.AUTOMATIC
            val duration = prefs.getString("autoplay_duration_limit", "-1")?.toLongOrNull()
                ?.takeIf { it in setOf(-1L, 0L, 300L, 600L, 1800L, 3600L) } ?: SIMILAR_DURATION
            return AutoplaySettings(
                mode,
                duration,
                prefs.getBoolean("autoplay_skip_failed", true),
                prefs.getBoolean("autoplay_avoid_watched", true),
                prefs.getBoolean("autoplay_avoid_repeated", true)
            )
        }
    }
}
