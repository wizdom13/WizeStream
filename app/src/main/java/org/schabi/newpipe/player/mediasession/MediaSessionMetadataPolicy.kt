/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player.mediasession

import androidx.media3.common.MediaMetadata
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.util.StreamTypeUtil

/** Merge resolved metadata without erasing the MediaItem's own title/artist during transitions. */
object MediaSessionMetadataPolicy {
    @JvmStatic
    fun merge(mediaItemMetadata: MediaMetadata, activeTag: MediaItemTag?): MediaMetadata {
        if (activeTag == null) return mediaItemMetadata

        val builder = mediaItemMetadata.buildUpon()
        activeTag.title?.takeIf { it.isNotBlank() }?.let(builder::setTitle)
        activeTag.uploaderName?.takeIf { it.isNotBlank() }?.let(builder::setArtist)

        if (activeTag is LocalMediaItemTag && activeTag.item.isLocalMedia) {
            // The initial Media3 item may have been built before the file tags were resolved.
            activeTag.title.takeIf { it.isNotBlank() }?.let {
                builder.setDisplayTitle(it).setDescription(it)
            }
            activeTag.albumTitle?.takeIf { it.isNotBlank() }?.let(builder::setAlbumTitle)
        }

        val seconds = activeTag.durationSeconds
        if (!StreamTypeUtil.isLiveStream(activeTag.streamType) &&
            seconds in 0..Long.MAX_VALUE / 1_000L
        ) {
            builder.setDurationMs(seconds * 1_000L)
        }
        return builder.build()
    }
}
