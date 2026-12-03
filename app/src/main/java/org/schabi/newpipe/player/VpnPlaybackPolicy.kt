/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.net.Uri
import androidx.media3.common.MediaItem
import org.schabi.newpipe.download.DownloadedCopyRepository
import org.schabi.newpipe.download.DownloadedStreamInfo
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.mediaitem.PlaceholderTag
import org.schabi.newpipe.player.mediasource.LoadedMediaSource

/** Classifies the engine's resolved source, independently of delayed presentation metadata. */
internal object VpnPlaybackPolicy {
    fun requiresNetwork(mediaItem: MediaItem?): Boolean {
        // An unresolved item may still resolve to a verified downloaded copy. Managed network
        // clients already block its extraction/loading; recheck when the source becomes known.
        if (mediaItem == null) return false
        val tag = MediaItemTag.from(mediaItem).orElse(null)
        if (tag is PlaceholderTag) return false

        val loaded = tag?.getMaybeExtras(LoadedMediaSource::class.java)?.orElse(null)
        val owner = loaded?.stream
        // LoadedMediaSource's public item retains the original online URL even for local copies.
        val child = loaded?.sourceForLiveRefresh?.mediaItem ?: mediaItem
        val uri = child.localConfiguration?.uri ?: return true
        if (uri.scheme !in setOf("content", "file")) return true

        if (tag is LocalMediaItemTag && tag.item.isLocalMedia &&
            (owner == null || owner === tag.item) && uri == Uri.parse(tag.item.url)
        ) {
            return false
        }

        val downloaded = tag?.maybeStreamInfo?.orElse(null) as? DownloadedStreamInfo ?: return true
        if (uri != Uri.parse(downloaded.copyUri)) return true
        // WrappingMediaSource forwards its prepared child's timeline unchanged. That current
        // child item has the verified copy's tag and URI, but no LoadedMediaSource extra.
        if (loaded == null) return false
        if (owner == null || owner.serviceId != downloaded.serviceId ||
            !DownloadedCopyRepository.sameSource(owner.serviceId, owner.url, downloaded.url)
        ) {
            return true
        }
        // Stale downloaded metadata cannot exempt a different child source or queue item.
        val childInfo = MediaItemTag.from(child).flatMap(MediaItemTag::getMaybeStreamInfo).orElse(null)
        return childInfo !== downloaded
    }
}
