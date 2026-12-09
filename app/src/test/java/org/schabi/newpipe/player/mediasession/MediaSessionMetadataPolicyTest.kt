/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player.mediasession

import android.app.Application
import androidx.media3.common.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueueItem

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MediaSessionMetadataPolicyTest {
    private val original = MediaMetadata.Builder()
        .setTitle("Video from Media3")
        .setArtist("Channel from Media3")
        .build()

    @Test
    fun preservesMediaItemInformationWhenActiveTagIsNotYetResolved() {
        val merged = MediaSessionMetadataPolicy.merge(original, null)
        assertEquals("Video from Media3", merged.title)
        assertEquals("Channel from Media3", merged.artist)
    }

    @Test
    fun resolvedTagUpdatesMetadataAndDuration() {
        val tag = mock(MediaItemTag::class.java)
        `when`(tag.title).thenReturn("Resolved video")
        `when`(tag.uploaderName).thenReturn("Resolved channel")
        `when`(tag.streamType).thenReturn(StreamType.VIDEO_STREAM)
        `when`(tag.durationSeconds).thenReturn(84L)

        val merged = MediaSessionMetadataPolicy.merge(original, tag)
        assertEquals("Resolved video", merged.title)
        assertEquals("Resolved channel", merged.artist)
        assertEquals(84_000L, merged.durationMs)
    }

    @Test
    fun localFileTagsRefreshTheInitialSessionSnapshot() {
        val item = PlayQueueItem.localMedia(
            "Filename", "content://local/42", 0L, null, null, null, "audio/mpeg", 42L, false, null
        )
        val tag = LocalMediaItemTag.of(item)
        val initial = tag.asMediaItem().mediaMetadata
        item.applyLocalMetadata("Track title", "Artist", "Album", 123L)

        val merged = MediaSessionMetadataPolicy.merge(initial, tag)
        assertEquals("Track title", merged.title)
        assertEquals("Track title", merged.displayTitle)
        assertEquals("Track title", merged.description)
        assertEquals("Artist", merged.artist)
        assertEquals("Album", merged.albumTitle)
        assertEquals(123_000L, merged.durationMs)
    }

    @Test
    fun missingLocalAlbumDoesNotEraseAnExistingAlbum() {
        val item = PlayQueueItem.localMedia(
            "Track", "content://local/43", 12L, null, null, null, "audio/mpeg", 43L, false, null
        )
        val initial = original.buildUpon().setAlbumTitle("Existing album").build()
        val merged = MediaSessionMetadataPolicy.merge(initial, LocalMediaItemTag.of(item))
        assertEquals("Existing album", merged.albumTitle)
    }

    @Test
    fun blankResolvedFieldsDoNotEraseExistingMedia3Metadata() {
        val tag = mock(MediaItemTag::class.java)
        `when`(tag.title).thenReturn("")
        `when`(tag.uploaderName).thenReturn("")
        `when`(tag.streamType).thenReturn(StreamType.LIVE_STREAM)
        val merged = MediaSessionMetadataPolicy.merge(original, tag)
        assertEquals("Video from Media3", merged.title)
        assertEquals("Channel from Media3", merged.artist)
    }
}
