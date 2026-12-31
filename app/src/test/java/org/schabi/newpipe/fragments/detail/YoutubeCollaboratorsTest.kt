package org.schabi.newpipe.fragments.detail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.channel.StaffInfoItem

class YoutubeCollaboratorsTest {
    private val owner = "https://www.youtube.com/channel/UC" + "a".repeat(22)
    private val guest = "https://www.youtube.com/channel/UC" + "b".repeat(22)

    private fun row(url: String, name: String = "Creator", service: Int = 0) = StaffInfoItem(service, url, name, null, "")

    @Test
    fun preservesProviderOrderAndDistinctChannelIdentitiesEvenWithMatchingNames() {
        val first = row(guest)
        val second = row(guest.dropLast(1) + "c")
        val rows = listOf(first, row(owner), row(guest, "Alias"), second)
        assertEquals(listOf(first, second), YoutubeCollaborators.channels(0, owner, rows))
    }

    @Test
    fun ignoresMissingDataMentionsExternalUrlsAndOtherProviders() {
        val rows = listOf(row("@mention"), row("$guest/extra"), row(guest, " "), row(guest, service = 1), row("https://example.org"))
        assertTrue(YoutubeCollaborators.channels(0, owner, rows).isEmpty())
        assertTrue(YoutubeCollaborators.channels(0, owner, null).isEmpty())
        assertTrue(YoutubeCollaborators.channels(0, null, listOf(row(guest))).isEmpty())
        assertTrue(YoutubeCollaborators.channels(1, owner, listOf(row(guest, service = 1))).isEmpty())
    }
}
