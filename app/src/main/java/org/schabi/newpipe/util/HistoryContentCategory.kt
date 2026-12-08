package org.schabi.newpipe.util

import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamType

/** Classify from explicit provider metadata or a known provider stream contract, not a title. */
object HistoryContentCategory {
    @JvmStatic
    fun fromStream(serviceId: Int, type: StreamType, providerCategory: String?, hasAlbum: Boolean = false): String? {
        // Bandcamp stream extractors return individual audio tracks; their category is the genre.
        if (serviceId == ServiceList.Bandcamp.serviceId && type == StreamType.AUDIO_STREAM) return "TRACKS"
        return fromProvider(providerCategory) ?: if (hasAlbum) "TRACKS" else null
    }

    @JvmStatic
    fun fromProvider(value: String?): String? = when (value?.trim()?.lowercase()) {
        "track", "tracks", "song" -> "TRACKS"
        "podcast", "podcasts", "podcast episode" -> "PODCASTS"
        "course", "courses", "course lesson" -> "COURSES"
        else -> null
    }
}
