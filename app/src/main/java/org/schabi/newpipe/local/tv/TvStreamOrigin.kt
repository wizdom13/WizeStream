/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tv

import org.json.JSONObject
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor

/** Alternatives can come from different directories and carry different original IDs. */
internal data class TvStreamOrigin(
    val url: String,
    val source: DirectStreamDescriptor.Source,
    val sourceName: String,
    val sourceUrl: String? = null,
    val channelId: String = "",
    val country: String = ""
) {
    fun json(): JSONObject = JSONObject().put("url", url).put("source", source.name)
        .put("sourceName", sourceName).put("sourceUrl", sourceUrl).put("channelId", channelId).put("country", country)

    companion object {
        fun parse(json: JSONObject): TvStreamOrigin? {
            val url = tvUrl(json.optString("url")) ?: return null
            val source = DirectStreamDescriptor.Source.entries.firstOrNull { it.name == json.optString("source") }
                ?.takeIf { it in setOf(DirectStreamDescriptor.Source.IPTV_ORG, DirectStreamDescriptor.Source.FREE_TV, DirectStreamDescriptor.Source.PLAYLIST) }
                ?: DirectStreamDescriptor.Source.UNKNOWN
            return TvStreamOrigin(
                url,
                source,
                json.optString("sourceName").take(128),
                tvUrl(json.optString("sourceUrl")),
                json.optString("channelId").take(256),
                json.optString("country").take(128)
            )
        }
    }
}

/** A custom tvg-id is not evidence that the playlist was obtained from IPTV-org. */
internal fun TvPlaylist.channelsWithOrigins(): List<TvChannel> = channels.map { channel ->
    channel.copy(
        origins = channel.urls.map { url ->
            channel.origins.firstOrNull { it.url == url } ?: TvStreamOrigin(
                url,
                DirectStreamDescriptor.Source.PLAYLIST,
                name,
                address,
                // Older directory caches contain normalized IDs; do not present those as originals.
                channelId = if (id.startsWith("directory:")) "" else channel.tvgId,
                country = channel.country
            )
        }
    )
}
