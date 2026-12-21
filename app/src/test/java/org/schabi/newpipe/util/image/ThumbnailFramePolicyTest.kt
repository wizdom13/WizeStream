/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.Frameset
import org.schabi.newpipe.extractor.stream.StreamType

class ThumbnailFramePolicyTest {
    @Test
    fun beginningMiddleAndEndSelectValidTilesIncludingAPartialLastPage() {
        val frames = Frameset(listOf("https://example.com/0.jpg", "https://example.com/1.jpg"), 160, 90, 7, 5_000, 2, 2)
        assertEquals(ThumbnailStoryboardFrame("https://example.com/0.jpg", 320, 0, 0, 160, 90), ThumbnailFramePolicy.select(frames, ThumbnailFramePosition.BEGINNING))
        assertEquals(ThumbnailStoryboardFrame("https://example.com/0.jpg", 320, 160, 90, 160, 90), ThumbnailFramePolicy.select(frames, ThumbnailFramePosition.MIDDLE))
        assertEquals(ThumbnailStoryboardFrame("https://example.com/1.jpg", 320, 0, 90, 160, 90), ThumbnailFramePolicy.select(frames, ThumbnailFramePosition.END))
        assertNull(ThumbnailFramePolicy.select(frames, ThumbnailFramePosition.ORIGINAL))
    }

    @Test
    fun missingPagesAndLargeCountsNeverSelectAnUnadvertisedPage() {
        val frames = Frameset(listOf("https://example.com/only.jpg"), 160, 90, Int.MAX_VALUE, 1, 2, 2)
        assertEquals(ThumbnailStoryboardFrame("https://example.com/only.jpg", 320, 160, 90, 160, 90), ThumbnailFramePolicy.select(frames, ThumbnailFramePosition.END))
        assertEquals(0L, ThumbnailFramePosition.END.index(0))
        assertEquals(Long.MAX_VALUE - 1, ThumbnailFramePosition.END.index(Long.MAX_VALUE))
        assertEquals(ThumbnailFramePosition.ORIGINAL, ThumbnailFramePosition.from("unknown"))
    }

    @Test
    fun invalidGeometryAndNonImageUrlsFallBackToArtwork() {
        listOf(
            Frameset(emptyList(), 160, 90, 5, 1, 2, 2),
            Frameset(listOf("https://example.com/page.jpg"), 0, 90, 5, 1, 2, 2),
            Frameset(listOf("https://example.com/page.jpg"), 2048, 2048, 5, 1, 100, 100),
            Frameset(listOf("https://example.com/page.jpg"), 160, 90, -1, 1, 2, 2),
            Frameset(listOf("https://example.com/page.jpg"), 160, 90, 5, 0, 2, 2)
        ).forEach { assertNull(ThumbnailFramePolicy.select(it, ThumbnailFramePosition.BEGINNING)) }
        listOf("file:///tmp/page.jpg", "content://media/1", "https://user:secret@example.com/page.jpg", "//example.com/page.jpg").forEach { url ->
            assertNull(ThumbnailFramePolicy.select(Frameset(listOf(url), 160, 90, 1, 1, 1, 1), ThumbnailFramePosition.BEGINNING))
        }
    }

    @Test
    fun localDecodingAcceptsOnlyKnownLocalSchemesAndAuthorities() {
        listOf(
            "file:///storage/emulated/0/Movies/video.mp4",
            "content://media/external/video/media/1",
            "content://com.android.externalstorage.documents/document/primary%3AMovies%2Fvideo.mp4",
            "content://com.android.providers.downloads.documents/document/1"
        ).forEach { assertTrue(it, ThumbnailFramePolicy.localUriAllowed(it)) }
        listOf(
            "https://example.com/video.mp4",
            "http://example.com/video.mp4",
            "file://example.com/video.mp4",
            "content://com.example.cloud/document/1",
            "relative/video.mp4",
            "file:relative.mp4"
        ).forEach { assertFalse(it, ThumbnailFramePolicy.localUriAllowed(it)) }
    }

    @Test
    fun youtubeFeedVideosCanUsePublishedFramesWithoutDuration() {
        assertTrue(ThumbnailFramePolicy.eligibleStoredVideo(StreamType.VIDEO_STREAM, -1, youtube = true))
        assertFalse(ThumbnailFramePolicy.eligibleStoredVideo(StreamType.VIDEO_STREAM, -1, youtube = false))
        assertFalse(ThumbnailFramePolicy.eligibleStoredVideo(StreamType.LIVE_STREAM, -1, youtube = true))
        assertFalse(ThumbnailFramePolicy.eligibleStoredVideo(StreamType.AUDIO_STREAM, -1, youtube = true))
        assertFalse(ThumbnailFramePolicy.eligibleStoredVideo(StreamType.VIDEO_STREAM, 0, youtube = true))
    }

    @Test
    fun liveAudioAndUnknownDurationRowsKeepOrdinaryArtwork() {
        assertTrue(ThumbnailFramePolicy.eligible(StreamType.VIDEO_STREAM, 30))
        assertTrue(ThumbnailFramePolicy.eligible(StreamType.POST_LIVE_STREAM, 30))
        assertFalse(ThumbnailFramePolicy.eligible(StreamType.LIVE_STREAM, 30))
        assertFalse(ThumbnailFramePolicy.eligible(StreamType.AUDIO_STREAM, 30))
        assertFalse(ThumbnailFramePolicy.eligible(StreamType.VIDEO_STREAM, -1))
    }
}
