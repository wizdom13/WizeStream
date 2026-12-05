/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListInfo
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

class InfoCacheCostTest {
    @Test
    fun largeResultCostsMoreThanNormalPageWithoutDiscardingItems() {
        val list = object : ListInfo<InfoItem>(0, "id", "https://example.test", "https://example.test", "Kiosk", emptyList(), emptyList()) {}
        list.relatedItems = emptyList()
        val emptyCost = InfoCacheCost.units(list)
        val item = StreamInfoItem(0, "https://example.test/track", "Track", org.schabi.newpipe.extractor.stream.StreamType.VIDEO_STREAM)
        list.relatedItems = List(3000) { item }
        assertTrue(InfoCacheCost.units(list) > 60)
        assertTrue(InfoCacheCost.units(list) > emptyCost)
        assertEquals(3000, list.relatedItems.size)
    }

    @Test
    fun continuationPayloadAndLongDescriptionAreBudgeted() {
        val list = object : ListInfo<InfoItem>(0, "id", "https://example.test", "https://example.test", "List", emptyList(), emptyList()) {}
        val initial = InfoCacheCost.units(list)
        list.nextPage = Page("https://example.test/next", ByteArray(1024 * 1024))
        assertTrue(InfoCacheCost.units(list) > initial + 60)
        val stream = StreamInfo(0, "https://example.test", "id", "Track")
        val streamInitial = InfoCacheCost.units(stream)
        stream.description = Description("a".repeat(81920), Description.PLAIN_TEXT)
        assertTrue(InfoCacheCost.units(stream) >= streamInitial + 9)
    }
}
