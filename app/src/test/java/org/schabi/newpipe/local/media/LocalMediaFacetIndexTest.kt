/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.R
import org.schabi.newpipe.fragments.detail.LocalMediaTechnicalMetadata

class LocalMediaFacetIndexTest {
    @Test
    fun formatAndLengthUseExistingSnapshot() {
        val audio = item(1, false)
        val video = item(2, true)
        val result = LocalMediaFacetIndex.groups(listOf(audio, video), LocalMediaFacet.FORMAT, false, { it.toString() }, { false }) {
            error("Unexpected file read")
        }!!
        assertEquals("MP3", result.single().title)
        assertEquals(listOf(audio), result.single().items)
        val lengths = LocalMediaFacetIndex.groups(
            listOf(video, video.copy(mediaStoreId = 3, durationSeconds = 1800)),
            LocalMediaFacet.LENGTH,
            true,
            { it.toString() },
            { false }
        ) { error("Unexpected file read") }!!
        assertEquals(setOf(R.string.local_media_filter_length_short.toString(), R.string.local_media_filter_length_long.toString()), lengths.map { it.title }.toSet())
    }

    @Test
    fun missingTrackUsesEmbeddedNumberWithoutReplacingExistingTags() {
        val known = item(1, false).copy(trackNumber = 7)
        val missing = item(2, false)
        val unreadable = item(3, false)
        val reads = mutableListOf<Long>()
        val result = LocalMediaFacetIndex.groups(listOf(known, missing, unreadable), LocalMediaFacet.TRACK, false, { "Unknown" }, { false }) {
            reads += it.mediaStoreId
            LocalMediaTechnicalMetadata(trackNumber = if (it == missing) "3/12" else "")
        }!!
        assertEquals(listOf(2L, 3L), reads)
        assertEquals(setOf("3", "7", "Unknown"), result.map { it.title }.toSet())
    }

    @Test
    fun rotatedVideoAndCodecGroupsUseTechnicalMetadata() {
        val video = item(1, true)
        val data = LocalMediaTechnicalMetadata(width = 1920, height = 1080, rotation = 90, audioCodec = "audio/aac")
        val resolution = LocalMediaFacetIndex.groups(listOf(video), LocalMediaFacet.RESOLUTION, true, { "Unknown" }, { false }) { data }!!
        assertEquals("1080 × 1920", resolution.single().title)
        val codec = LocalMediaFacetIndex.groups(listOf(video), LocalMediaFacet.AUDIO_CODEC, true, { "Unknown" }, { false }) { data }!!
        assertEquals("audio/aac", codec.single().title)
        assertEquals(LocalMediaGroupKind.VIDEO_FACET, codec.single().kind)
    }

    @Test
    fun cancellationDiscardsPartialGroups() {
        var reads = 0
        assertNull(
            LocalMediaFacetIndex.groups(listOf(item(1, true), item(2, true)), LocalMediaFacet.GENRE, true, { "Unknown" }, { reads > 0 }) {
                reads++
                LocalMediaTechnicalMetadata(genre = "Jazz")
            }
        )
        assertEquals(1, reads)
    }

    private fun item(id: Long, video: Boolean) = LocalMediaItem(
        mediaStoreId = id, contentUri = "content://media/$id", title = "Media $id",
        artist = "", album = "", folder = "Media", mimeType = if (video) "video/mp4" else "audio/mpeg",
        durationSeconds = 60, addedAtSeconds = id, isVideo = video
    )
}
