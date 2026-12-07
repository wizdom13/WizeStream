/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import java.io.Serializable

/** Source metadata travels with its stream, independently of the visible directory or player UI. */
data class DirectStreamDescriptor(
    val profileId: String,
    val source: Source = Source.UNKNOWN,
    val sourceName: String = "",
    val sourceUrl: String? = null,
    val channelId: String = "",
    val country: String = "",
    val language: String = "",
    val genres: String = "",
    val websiteUrl: String? = null,
    val codec: String = "",
    val bitrateKbps: Int = 0,
    val favoriteUrls: List<String> = emptyList(),
    val radioBrowseOrigin: RadioBrowseOrigin? = null
) : Serializable {
    enum class Source { RADIO_BROWSER, IPTV_ORG, FREE_TV, PLAYLIST, CUSTOM, UNKNOWN }

    companion object {
        private const val serialVersionUID = 1L
    }
}

/** Optional radio category snapshot. Older serialized queues deserialize it as null. */
data class RadioBrowseOrigin(
    val country: String,
    val language: String,
    val genre: String
) : Serializable {
    companion object {
        private const val serialVersionUID = 1L
    }
}
