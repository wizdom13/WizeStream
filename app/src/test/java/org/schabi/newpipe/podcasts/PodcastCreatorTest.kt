package org.schabi.newpipe.podcasts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PodcastCreatorTest {
    private val current = PodcastCatalog.Show("US", 42, "feed", "Show", "Studio", 9, emptySet())
    private val other = current.copy(id = 43, feed = "other")

    @Test
    fun exactFeedAndUnambiguousArtistAreRequired() {
        assertNull(PodcastCreator.identity("US", "feed", listOf(other)))
        assertNull(PodcastCreator.identity("US", "feed", listOf(current, current.copy(artistId = 10))))
        assertNull(PodcastCreator.identity("US", "feed", listOf(current.copy(artistId = null))))
        assertEquals(current, PodcastCreator.identity("US", "feed", listOf(current)))
    }

    @Test
    fun filtersTheCurrentShowSameNameDifferentStudioAndOtherCountries() {
        val rows = listOf(current, other, other, other.copy(artistId = 10, feed = "third"), other.copy(country = "LB", feed = "fourth"))
        assertEquals(listOf(other), PodcastCreator.others(current, rows))
    }
}
