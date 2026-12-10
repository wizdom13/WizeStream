/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.os.Parcel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class PluginSandboxListingMetadataTest {
    @Test
    fun wireRoundTripPreservesProviderMetadataAndDetachesWithoutUnbrokeredImages() {
        val item = PluginSandboxExtractorWire.Item(
            PluginSandboxExtractorWire.Kind.STREAM, "https://example.invalid/watch/one", "Title",
            "https://example.invalid/image", "Channel", StreamType.VIDEO_STREAM, 42, 12,
            "https://example.invalid/channel/one", "channel-id", true, false, null, 12345, true
        )
        val detail = PluginSandboxExtractorWire.Detail(
            "one",
            item,
            "Description",
            null,
            null,
            false,
            emptyList(),
            listOf("Science", "علوم"),
            "Education",
            "ar",
            StreamExtractor.Privacy.PUBLIC,
            0
        )
        val request = PluginSandboxExtractorWire.Request(1, 2, PluginSandboxExtractorWire.Operation.STREAM, item.url)
        val expected = PluginSandboxExtractorWire.Result(emptyList(), detail = detail)
        val parcel = Parcel.obtain()
        try {
            PluginSandboxExtractorWire.writeResult(parcel, request, expected)
            parcel.setDataPosition(0)
            val result = PluginSandboxExtractorWire.readResult(parcel, request)
            assertEquals(expected, result)
            val detached = PluginSandboxListingItems.detach(123, requireNotNull(result.detail).item) as StreamInfoItem
            assertEquals(123, detached.serviceId)
            assertEquals(item.uploaderUrl, detached.uploaderUrl)
            assertEquals(item.uploaderId, detached.uploaderId)
            assertTrue(detached.requiresMembership())
            assertNull(detached.upcomingStatus)
            val uploadDate = requireNotNull(detached.uploadDate)
            assertEquals(12345L, uploadDate.offsetDateTime().toInstant().toEpochMilli())
            assertTrue(uploadDate.isApproximation)
            assertNull(detached.thumbnailUrl)
        } finally {
            parcel.recycle()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun streamWithUnknownMembershipCannotMaterializeAsUnrestrictedContent() {
        val item = PluginSandboxExtractorWire.Item(PluginSandboxExtractorWire.Kind.STREAM, "https://example.invalid/watch/one", "Title", null, null, StreamType.VIDEO_STREAM, 42, 12)
        PluginSandboxListingItems.detach(123, item)
    }
}
