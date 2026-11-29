/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import android.content.Context
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.local.radio.RadioStation
import org.schabi.newpipe.local.radio.RadioStationStore
import org.schabi.newpipe.local.tv.TvLibrary
import org.schabi.newpipe.local.tv.TvPlaylistStore
import org.schabi.newpipe.local.tv.channelsWithOrigins
import org.schabi.newpipe.profiles.ProfileManager

/** Detail actions are scoped to the profile that selected the stream, never a replacement profile. */
object DirectStreamFavorites {
    suspend fun isFavorite(context: Context, item: PlayQueueItem): Boolean? = withContext(Dispatchers.IO) {
        val descriptor = item.directStreamDescriptor ?: return@withContext null
        if (!owns(context, descriptor)) return@withContext null
        val value = when {
            item.isRadio -> RadioStationStore(context, descriptor.profileId).read().any { it.url == item.url }

            item.isLiveTv -> {
                val library = TvPlaylistStore(context, descriptor.profileId).read()
                val urls = favoriteUrls(library, item, descriptor) ?: return@withContext null
                urls.any(library.favorites::contains)
            }

            else -> return@withContext null
        }
        value.takeIf { owns(context, descriptor) }
    }

    suspend fun setFavorite(context: Context, item: PlayQueueItem, favorite: Boolean): Boolean = withContext(Dispatchers.IO) {
        val descriptor = item.directStreamDescriptor ?: return@withContext false
        if (!owns(context, descriptor)) return@withContext false
        when {
            item.isRadio -> RadioStationStore(context, descriptor.profileId).setFavorite(
                RadioStation(
                    item.title, item.url, item.uploader, item.mimeType == "application/x-mpegURL", item.localThumbnailUrl,
                    descriptor.channelId, descriptor.country, descriptor.language, descriptor.genres, descriptor.websiteUrl,
                    descriptor.codec, descriptor.bitrateKbps, descriptor.source
                ),
                favorite
            )

            item.isLiveTv -> {
                var updated = false
                TvPlaylistStore(context, descriptor.profileId).update { library ->
                    if (!owns(context, descriptor)) return@update library
                    val urls = favoriteUrls(library, item, descriptor) ?: return@update library
                    updated = true
                    library.copy(favorites = if (favorite) library.favorites + urls else library.favorites - urls)
                }
                updated && owns(context, descriptor)
            }

            else -> false
        }
    }

    private fun owns(context: Context, descriptor: DirectStreamDescriptor): Boolean = ProfileManager.getActiveProfileId(context) == descriptor.profileId &&
        ProfileManager.getProfile(context, descriptor.profileId) != null

    private fun favoriteUrls(library: TvLibrary, item: PlayQueueItem, descriptor: DirectStreamDescriptor): Set<String>? {
        val selectedUrls = descriptor.favoriteUrls.toSet() + item.url
        val channels = library.playlists.flatMap { it.channelsWithOrigins() }.filter { channel ->
            channel.urls.any(selectedUrls::contains) || descriptor.channelId.isNotEmpty() &&
                descriptor.source in setOf(DirectStreamDescriptor.Source.IPTV_ORG, DirectStreamDescriptor.Source.FREE_TV) &&
                channel.origins.any {
                    it.source == descriptor.source && it.sourceUrl == descriptor.sourceUrl &&
                        normalizedId(it.channelId) == normalizedId(descriptor.channelId)
                }
        }
        return channels.flatMap { it.urls }.toSet().takeIf { it.isNotEmpty() }
    }

    private fun normalizedId(value: String): String = value.replace(Regex("@(SD|HD|FHD|UHD|4K|8K)$", RegexOption.IGNORE_CASE), "").lowercase(Locale.ROOT)
}
