/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamType

class TagContentMetadataTest {
    @Test
    fun typeAndDurationUseOnlyProviderEvidence() {
        assertEquals(TagContentType.SHORT, TagContentMetadata.type(StreamType.VIDEO_STREAM, true))
        assertEquals(TagContentType.AUDIO, TagContentMetadata.type(StreamType.AUDIO_STREAM, false))
        assertEquals(TagContentType.LIVE, TagContentMetadata.type(StreamType.LIVE_STREAM, false))
        assertNull(TagContentMetadata.type(StreamType.NONE, false))
        assertNull(TagContentMetadata.duration(StreamType.LIVE_STREAM, 300))
        assertNull(TagContentMetadata.duration(StreamType.VIDEO_STREAM, -1))
        assertEquals(300L, TagContentMetadata.duration(StreamType.VIDEO_STREAM, 300))
    }

    @Test
    fun customPublicationRangeIncludesWholeUtcDayAndRejectsInvalidDates() {
        val (start, end) = TagContentMetadata.publicationRange("2024-02-29", "2024-02-29")
        assertEquals(86_400_000L, checkNotNull(end) - checkNotNull(start))
        assertEquals(null to null, TagContentMetadata.publicationRange("", ""))
        assertTrue(runCatching { TagContentMetadata.publicationRange("2025-02-29", "") }.isFailure)
        assertTrue(runCatching { TagContentMetadata.publicationRange("2025-03-01", "2025-02-28") }.isFailure)
    }

    @Test
    fun customDurationUsesInclusiveMinutesAndRejectsReverseOrNegativeRanges() {
        assertEquals(60L to 600L, TagContentMetadata.durationRange("1", "10"))
        assertEquals(null to 0L, TagContentMetadata.durationRange("", "0"))
        assertTrue(runCatching { TagContentMetadata.durationRange("-1", "") }.isFailure)
        assertTrue(runCatching { TagContentMetadata.durationRange("10", "1") }.isFailure)
    }
}
