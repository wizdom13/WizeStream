package org.schabi.newpipe.player.helper

import android.content.Context
import androidx.preference.PreferenceManager
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.rss.RssLinks
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.profiles.ProfileManager

object ChannelSkipPreferences {
    const val MAX_SECONDS = 3600

    @JvmStatic
    fun isAvailable(info: StreamInfo): Boolean = when (info.streamType) {
        StreamType.VIDEO_STREAM -> !info.uploaderUrl.isNullOrBlank()
        StreamType.AUDIO_STREAM -> isShow(info.serviceId, info.uploaderUrl)
        else -> false
    }

    @JvmStatic
    fun isShow(serviceId: Int, url: String?): Boolean = serviceId == ServiceList.Podcasts.serviceId && url != null && RssLinks.isChannelUrl(url)

    internal fun key(profile: String, service: Int, uploader: String): String? = ChannelPlaybackProfileManager.profileKey(service, uploader)?.let {
        "channel_skip.v1.$profile." + it.removePrefix("channel_playback_profile.v1.")
    }

    @JvmStatic
    fun startSeconds(context: Context, info: StreamInfo): Int = read(context, info.serviceId, info.uploaderUrl, ".start")

    @JvmStatic
    fun endSeconds(context: Context, info: StreamInfo): Int = read(context, info.serviceId, info.uploaderUrl, ".end")

    @JvmStatic
    fun save(context: Context, info: StreamInfo, start: Int, end: Int) {
        save(context, info.serviceId, info.uploaderUrl ?: return, start, end)
    }

    internal fun save(context: Context, service: Int, url: String, start: Int, end: Int) {
        require(start in 0..MAX_SECONDS && end in 0..MAX_SECONDS)
        val key = key(ProfileManager.getActiveProfileId(context), service, url)
            ?: return
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putInt(key + ".start", start).putInt(key + ".end", end).apply()
    }

    internal fun read(context: Context, service: Int, url: String?, suffix: String): Int {
        val key = key(ProfileManager.getActiveProfileId(context), service, url ?: return 0)
            ?: return 0
        return PreferenceManager.getDefaultSharedPreferences(context)
            .getInt(key + suffix, 0).coerceIn(0, MAX_SECONDS)
    }
}
