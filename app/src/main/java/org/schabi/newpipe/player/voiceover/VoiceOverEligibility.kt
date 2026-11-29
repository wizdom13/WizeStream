/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.voiceover

import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType

data class VoiceOverVideo(val id: String, val durationSeconds: Long, val sourceLanguage: String)

/** Only extractor-confirmed public, finite YouTube videos can leave the device. */
object VoiceOverEligibility {
    private val youtubeId = Regex("[A-Za-z0-9_-]{11}")

    fun video(info: StreamInfo?, liveTimeline: Boolean): VoiceOverVideo? {
        if (info == null || info.serviceId != ServiceList.YouTube.serviceId ||
            info.streamType != StreamType.VIDEO_STREAM || liveTimeline ||
            info.privacy != StreamExtractor.Privacy.PUBLIC || info.requiresMembership() ||
            info.duration !in 1..14_400L || !youtubeId.matches(info.id)
        ) {
            return null
        }
        val language = info.languageInfo?.language
            ?.takeIf { it in VoiceOverLanguages.sourceLanguages }
            ?: VoiceOverLanguages.AUTO
        return VoiceOverVideo(info.id, info.duration, language)
    }
}
