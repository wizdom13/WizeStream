/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.kiosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.util.StreamCacheLifetime

class KioskBrowseInfoTest {
    private val service = ServiceList.FIRST_DYNAMIC_PLUGIN_ID
    private val url = "https://example.invalid/discover"
    private val stream = StreamInfoItem(service, "https://example.invalid/stream", "Stream", StreamType.VIDEO_STREAM)
    private val playlist = PlaylistInfoItem(service, "https://example.invalid/album", "Album")
    private val channel = ChannelInfoItem(service, "https://example.invalid/channel", "Channel")

    @Test
    fun mixedAggregationAndLegacyProjectionKeepTheirOwnItemTypes() {
        val page = Page("$url?page=2", "2")
        val error = IllegalArgumentException("Fixture")
        val source = InfoItemsPage<InfoItem>(listOf(playlist, stream, channel), page, listOf(error), 3)

        @Suppress("UNCHECKED_CAST")
        val extractor = mock(KioskExtractor::class.java) as KioskExtractor<InfoItem>
        `when`(extractor.serviceId).thenReturn(service)
        `when`(extractor.linkHandler).thenReturn(ListLinkHandler(url, url, "fixture", emptyList(), emptyList()))
        `when`(extractor.name).thenReturn("Fixture")
        // The shared helper consults the provider's comments configuration.
        `when`(extractor.service).thenReturn(ServiceList.YouTube)
        `when`(extractor.initialPage).thenReturn(source)

        val mixed = KioskBrowseInfo.getInfo(extractor)
        assertEquals(listOf(playlist, stream, channel), mixed.relatedItems)
        assertSame(page, mixed.nextPage)
        assertEquals(listOf(error), mixed.errors)
        assertEquals(3, mixed.filteredCount)
        assertEquals(60_000L, StreamCacheLifetime.expiration(mixed, 300_000L))

        val legacy = KioskInfo.getInfo(extractor)
        assertEquals(listOf(stream), legacy.relatedItems)
        assertSame(page, legacy.nextPage)
        assertEquals(listOf(error), legacy.errors)
    }

    @Test
    fun continuationPreservesOrderErrorsAndPaginationInBothContracts() {
        val page = Page("$url?page=3", "3")
        val source = InfoItemsPage<InfoItem>(listOf(channel, playlist, stream), page, emptyList(), 2)
        val mixed = KioskBrowsePages.mixed(source)
        assertEquals(source.items, mixed.items)
        assertSame(page, mixed.nextPage)
        assertEquals(2, mixed.filteredCount)

        val legacy = KioskBrowsePages.streamsOnly(source)
        assertEquals(listOf(stream), legacy.items)
        assertSame(page, legacy.nextPage)
        assertEquals(2, legacy.filteredCount)
    }
}
