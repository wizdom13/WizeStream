/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubePublishedFramesTest {
    private val id = "aB3_dE-fG12"
    private val watch = "https://www.youtube.com/watch?v=$id"

    @Test
    fun acceptsOnlyExactIdsFromKnownYoutubeVideoRoutes() {
        listOf(
            watch,
            "$watch&t=20",
            "https://youtu.be/$id?t=20",
            "https://m.youtube.com/shorts/$id",
            "https://www.youtube.com/live/$id",
            "https://www.youtube.com/embed/$id"
        ).forEach { assertEquals(it, id, YoutubePublishedFrames.videoId(it)) }
        listOf(
            "https://example.com/watch?v=$id",
            "https://youtube.com.example.com/watch?v=$id",
            "https://www.youtube.com:444/watch?v=$id",
            "https://user@www.youtube.com/watch?v=$id",
            "http://www.youtube.com/watch?v=$id",
            "$watch-extra",
            "$watch&v=$id",
            "https://www.youtube.com/playlist?v=$id",
            "https://youtu.be/$id/extra",
            "https://www.youtube.com/watch?v=short"
        ).forEach { assertNull(it, YoutubePublishedFrames.videoId(it)) }
    }

    @Test
    fun mapsPositionsAndRespectsQualityWithoutRequestingOriginal() {
        val root = "https://i.ytimg.com/vi/$id/"
        val positions = listOf(ThumbnailFramePosition.BEGINNING, ThumbnailFramePosition.MIDDLE, ThumbnailFramePosition.END)
        positions.forEachIndexed { index, position ->
            val number = index + 1
            assertEquals(
                listOf("${root}maxres$number.jpg", "${root}hq$number.jpg", "${root}mq$number.jpg"),
                YoutubePublishedFrames.candidates(watch, position, PreferredImageQuality.HIGH).map { it.url }
            )
            for (quality in listOf(PreferredImageQuality.LOW, PreferredImageQuality.MEDIUM)) {
                assertEquals(
                    listOf("${root}mq$number.jpg", "${root}hq$number.jpg"),
                    YoutubePublishedFrames.candidates(watch, position, quality).map { it.url }
                )
            }
        }
        assertTrue(YoutubePublishedFrames.candidates(watch, ThumbnailFramePosition.ORIGINAL, PreferredImageQuality.HIGH).isEmpty())
        assertTrue(YoutubePublishedFrames.candidates(watch, ThumbnailFramePosition.END, PreferredImageQuality.NONE).isEmpty())
    }

    @Test
    fun rejectsSmallSuccessfulHttpPlaceholderImages() {
        val candidates = YoutubePublishedFrames.candidates(watch, ThumbnailFramePosition.END, PreferredImageQuality.HIGH)
        for (candidate in candidates) {
            assertFalse(candidate.accepts(120, 90))
            assertFalse(candidate.accepts(0, 0))
            assertTrue(candidate.accepts(candidate.width, candidate.height))
        }
    }

    @Test
    fun fallbackStopsAtFirstValidFrameAndDoesNotContinueAfterRetirement() {
        val candidates = YoutubePublishedFrames.candidates(watch, ThumbnailFramePosition.MIDDLE, PreferredImageQuality.HIGH)
        val visited = mutableListOf<String>()
        val value = YoutubePublishedFrames.firstAvailable(candidates, { true }) { candidate ->
            visited.add(candidate.url)
            candidate.url.takeIf { candidate.width == 480 }
        }
        assertEquals(candidates[1].url, value)
        assertEquals(candidates.take(2).map { it.url }, visited)
        visited.clear()
        assertNull(
            YoutubePublishedFrames.firstAvailable<String>(candidates, { true }) { candidate ->
                visited.add(candidate.url)
                null
            }
        )
        assertEquals(candidates.map { it.url }, visited)
        var active = true
        visited.clear()
        assertNull(
            YoutubePublishedFrames.firstAvailable(candidates, { active }) { candidate ->
                visited.add(candidate.url)
                active = false
                candidate.url
            }
        )
        assertEquals(listOf(candidates.first().url), visited)
    }
}
