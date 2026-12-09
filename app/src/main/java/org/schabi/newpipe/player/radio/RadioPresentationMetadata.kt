/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.radio

import android.net.Uri
import androidx.media3.common.MediaMetadata
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.mediasession.MediaSessionMetadataPolicy

/** Changes display values without mutating the queue item or replacing its playing media source. */
internal class RadioPresentationTag(private val stationTag: LocalMediaItemTag, private val track: RadioTrack?) : MediaItemTag by stationTag {
    override fun <T> withExtras(extra: T & Any): MediaItemTag = RadioPresentationTag(stationTag.withExtras(extra), track)

    override fun getTitle(): String = track?.title ?: stationTag.title

    override fun getUploaderName(): String = if (track == null) {
        stationTag.uploaderName
    } else {
        listOfNotNull(track.artist, stationTag.item.title).distinct().joinToString(" · ")
    }

    override fun getAlbumTitle(): String? = track?.album
}

internal object RadioPresentationMetadata {
    fun merge(
        base: MediaMetadata,
        tag: MediaItemTag?,
        nowPlaying: RadioNowPlaying?,
        savedArtwork: ByteArray? = null,
        showArtwork: Boolean = true
    ): MediaMetadata {
        val resolved = MediaSessionMetadataPolicy.merge(base, tag)
        val station = nowPlaying?.station ?: return resolved
        if (tag?.serviceId != station.serviceId || tag.streamUrl != station.url) return resolved
        val track = nowPlaying.track
        val artwork = if (showArtwork) track?.artwork?.bytes() ?: savedArtwork else null
        return resolved.buildUpon()
            .setTitle(track?.title ?: station.title)
            .setArtist(track?.artist ?: station.title)
            .setDisplayTitle(tag.title)
            .setDescription(station.title)
            .setAlbumTitle(track?.album)
            .setAlbumArtist(null)
            .setDurationMs(null)
            .setArtworkUri(if (!showArtwork || artwork != null) null else station.localThumbnailUrl?.let(Uri::parse))
            .setArtworkData(artwork, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            .build()
    }
}
