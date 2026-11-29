/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tv

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem

internal object TvPlaybackQueue {
    fun create(channels: List<TvChannel>, selected: TvChannel, stream: String, profileId: String): LocalMediaPlayQueue? {
        val index = channels.indexOf(selected)
        if (index < 0 || stream !in selected.urls) return null
        val items = channels.mapIndexed { position, channel ->
            val url = if (position == index) stream else channel.url
            val path = url.toHttpUrlOrNull()?.encodedPath.orEmpty()
            val mime = when {
                channel.hls || path.endsWith(".m3u8", true) -> "application/x-mpegURL"
                path.endsWith(".mpd", true) -> "application/dash+xml"
                else -> null
            }
            val origin = channel.origins.firstOrNull { it.url == url }
            PlayQueueItem.liveTv(channel.name, url, channel.group, mime, channel.logo).apply {
                directStreamDescriptor = DirectStreamDescriptor(
                    profileId = profileId,
                    source = origin?.source ?: DirectStreamDescriptor.Source.UNKNOWN,
                    sourceName = origin?.sourceName.orEmpty(),
                    sourceUrl = origin?.sourceUrl,
                    channelId = origin?.channelId.orEmpty(),
                    country = origin?.country ?: channel.country,
                    genres = channel.group,
                    favoriteUrls = channel.urls.toList()
                )
            }
        }
        return LocalMediaPlayQueue(items, index)
    }
}
