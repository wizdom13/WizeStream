package org.schabi.newpipe.player.autoplay

import androidx.annotation.StringRes
import org.schabi.newpipe.R

internal enum class AutoplayReason(@StringRes val text: Int) {
    RELATED(R.string.autoplay_reason_related),
    PERSONALIZED(R.string.autoplay_reason_personalized),
    MUSIC(R.string.autoplay_reason_music),
    SAME_CHANNEL(R.string.autoplay_reason_channel);

    companion object {
        fun select(settings: AutoplaySettings, personalized: Boolean, music: Boolean): AutoplayReason = when {
            settings.mode == AutoplaySettings.Mode.SAME_CHANNEL -> SAME_CHANNEL
            settings.mode == AutoplaySettings.Mode.MUSIC || music -> MUSIC
            personalized -> PERSONALIZED
            else -> RELATED
        }
    }
}
