package org.schabi.newpipe.podcasts

import org.junit.Assert.assertEquals
import org.junit.Test

class PodcastCountriesTest {
    @Test
    fun offByDefaultAndOnlyValidMarketsAreKept() {
        assertEquals(emptyList<String>(), PodcastCountries.valid(emptySet()))
        assertEquals(listOf("LB", "US"), PodcastCountries.valid(setOf("LB", "US", "XX", "GB&x=1")))
        assertEquals(5, PodcastCountries.valid(setOf("US", "GB", "CA", "DE", "FR", "LB")).size)
    }
}
