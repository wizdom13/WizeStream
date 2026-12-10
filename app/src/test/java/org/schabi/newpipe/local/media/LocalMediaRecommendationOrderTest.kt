/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.database.history.model.LocalMediaAffinityRow
import org.schabi.newpipe.extractor.stream.StreamType

class LocalMediaRecommendationOrderTest {
    private val now = 1_800_000_000_000L

    @Test
    fun recentReplaysAndMatchingAlbumRankAboveUnrelatedItemsWithoutInventingProviderIdentity() {
        val order = LocalMediaRecommendationOrder(
            listOf(
                LocalMediaAffinityRow("content://local/1", "Artist", "Album", StreamType.AUDIO_STREAM, now, 10),
                LocalMediaAffinityRow("content://local/2", "Other", "Other album", StreamType.AUDIO_STREAM, now - 90L * 86_400_000, 1)
            ),
            now
        )
        val replay = item("content://local/1", "artist", "ALBUM")
        val album = item("content://local/3", "artist", "album")
        val artist = item("content://local/4", "artist", "Other album")
        val different = item("content://local/5", "unrelated", "album")
        assertTrue(order.score(replay) > order.score(album))
        assertTrue(order.score(album) > order.score(artist))
        assertTrue(order.score(artist) > order.score(different))
        assertEquals(0.0, order.score(different), 0.0)
        assertEquals(0.0, order.score(album.copy(isVideo = true)), 0.0)
    }

    @Test
    fun unknownMetadataDoesNotGroupUnrelatedFilesAndHistoryIsBounded() {
        val rows = List(200) { LocalMediaAffinityRow("content://local/$it", "<unknown>", null, StreamType.AUDIO_STREAM, now, 1) } +
            LocalMediaAffinityRow("content://local/extra", "Artist", "Album", StreamType.AUDIO_STREAM, now, 100)
        val order = LocalMediaRecommendationOrder(rows, now)
        assertEquals(0.0, order.score(item("content://local/new", "<unknown>", "")), 0.0)
        assertEquals(0.0, order.score(item("content://local/extra", "Artist", "Album")), 0.0)
        assertTrue(order.score(item("content://local/1", "<unknown>", "")) > 0.0)
    }

    @Test
    fun aDeletedLikedFileStillRanksOtherMatchingLocalMetadataWithoutProviderIdentity() {
        val deleted = LocalFileLike("content://local/deleted", "Missing track", "Artist", "Album", false, 10, now)
        val order = LocalMediaRecommendationOrder(emptyList(), now, listOf(deleted))
        assertTrue(order.score(item("content://local/new", "artist", "album")) > order.score(item("content://local/new", "other", "album")))
        assertTrue(
            order.score(item("content://local/deleted", "artist", "album").copy(addedAtSeconds = 10)) >
                order.score(item("content://local/deleted", "artist", "album").copy(addedAtSeconds = 20))
        )
    }

    private fun item(uri: String, artist: String, album: String) = LocalMediaItem(
        mediaStoreId = -1,
        contentUri = uri,
        title = "Track",
        artist = artist,
        album = album,
        folder = "Music",
        mimeType = "audio/mpeg",
        durationSeconds = 120,
        addedAtSeconds = 0,
        isVideo = false
    )
}
