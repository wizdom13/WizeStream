/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.peertube.extractors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PeertubeCreationDateTest {
    @Test
    fun preservesTheProviderCalendarMonth() {
        assertEquals("2020-02", PeertubeCreationDate.month("2020-02-29T10:00:00.123Z"))
        assertEquals("2020-03", PeertubeCreationDate.month("2020-03-01T00:30:00+02:00"))
    }

    @Test
    fun omitsMissingMalformedOrUnboundedValues() {
        listOf(null, "", "2021-02-29T00:00:00Z", "2020-01-01", "2020-01-01T00:00:00", "x".repeat(100))
            .forEach { assertNull(PeertubeCreationDate.month(it)) }
    }
}
