package org.schabi.newpipe.player.autoplay

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.schabi.newpipe.extractor.services.rss.RssLinks
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class PersonalizedAutoplayTest {
    private fun item(id: String, title: String) = StreamInfoItem(
        0,
        "https://example.org/$id",
        title,
        StreamType.VIDEO_STREAM
    ).apply { uploaderUrl = "https://example.org/channel/$id" }

    @Test
    fun podcastEpisodesNeverAccessPersonalizationState() {
        val context = mock(Context::class.java)
        val episode = RssLinks.episodeUrl("https://example.org/feed.xml", "episode-1")
        assertNull(PersonalizedAutoplay.capture(context, 0, episode))
        verifyNoInteractions(context)
    }

    @Test
    fun explicitInterestsBoostOnlyLocallyEligibleCandidates() {
        val a = item("a", "General news")
        val b = item("b", "Acoustic guitar lesson")
        val excluded = item("c", "Acoustic guitar")
        val ranked = PersonalizedAutoplay.combine(
            listOf(b, a),
            listOf(a, b, excluded),
            setOf(b.uploaderUrl),
            listOf("acoustic guitar")
        )
        assertEquals(b, ranked.first())
        assertFalse(excluded in ranked)
    }
}
