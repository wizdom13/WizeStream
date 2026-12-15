/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.stations

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okio.Buffer
import okio.ForwardingSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StationAvailabilityChecksTest {
    @Test
    fun distinguishesMediaEvidenceFromHtmlAndEmptyResponses() {
        assertEquals(StationStatus.AVAILABLE, StationAvailabilityChecks.classify("audio/mpeg", byteArrayOf(1, 2)))
        assertEquals(StationStatus.AVAILABLE, StationAvailabilityChecks.classify("application/vnd.apple.mpegurl", "#EXTM3U\n#EXTINF:8,\nsegment.ts".toByteArray()))
        assertEquals(StationStatus.UNKNOWN, StationAvailabilityChecks.classify("text/html", "<html>error</html>".toByteArray()))
        assertEquals(StationStatus.UNKNOWN, StationAvailabilityChecks.classify("audio/mpeg", byteArrayOf()))
    }

    @Test
    fun fragmentedPlaylistsRequireMediaEvidenceWithinTheSampleBudget() {
        val input = Buffer().writeUtf8("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=64000\nradio.m3u8")
        val chunks = object : ForwardingSource(input) {
            override fun read(sink: Buffer, byteCount: Long): Long = super.read(sink, minOf(3L, byteCount))
        }
        assertEquals(StationStatus.AVAILABLE, StationAvailabilityChecks.readSample("application/vnd.apple.mpegurl", chunks))
        assertEquals(StationStatus.UNKNOWN, StationAvailabilityChecks.readSample("audio/x-mpegurl", Buffer().writeUtf8("#EXTM3U")))
        val oversized = Buffer().writeUtf8("#EXTM3U\n" + " ".repeat(4096) + "#EXTINF:5,")
        val before = oversized.size
        assertEquals(StationStatus.UNKNOWN, StationAvailabilityChecks.readSample("audio/mpegurl", oversized))
        assertEquals(4096L, before - oversized.size)
    }

    @Test
    fun directAudioDoesNotWaitForAnotherRead() {
        val source = object : ForwardingSource(Buffer().writeUtf8("ID3")) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                check(sink.size == 0L)
                return super.read(sink, byteCount)
            }
        }
        assertEquals(StationStatus.AVAILABLE, StationAvailabilityChecks.readSample("audio/mpeg", source))
    }

    @Test
    fun alternativesKeepInconclusiveStationsUnknown() = runBlocking {
        val station = StationCheckEntry("a", "A", listOf("first", "second"))
        assertEquals(
            StationStatus.AVAILABLE,
            StationAvailabilityChecks.checkEntry(station) {
                if (it == "second") StationStatus.AVAILABLE else StationStatus.UNAVAILABLE
            }
        )
        assertEquals(StationStatus.UNAVAILABLE, StationAvailabilityChecks.checkEntry(station) { StationStatus.UNAVAILABLE })
        assertEquals(StationStatus.UNKNOWN, StationAvailabilityChecks.checkEntry(station) { StationStatus.UNKNOWN })
        assertEquals(StationStatus.UNKNOWN, StationAvailabilityChecks.checkEntry(station.copy(urls = listOf("a", "b", "c", "d"))) { StationStatus.UNAVAILABLE })
    }

    @Test
    fun checksOnlySelectedUniqueEntriesWithBoundedConcurrency() = runBlocking {
        var active = 0
        var peak = 0
        val completed = mutableSetOf<String>()
        val entries = (1..12).map { StationCheckEntry(it.toString(), "Station $it", listOf(it.toString())) }
        StationAvailabilityChecks.run(
            entries + entries.first(),
            probe = {
                active++
                peak = maxOf(peak, active)
                delay(5)
                active--
                StationStatus.AVAILABLE
            }
        ) { entry, _ -> completed += entry.key }
        assertEquals(entries.map { it.key }.toSet(), completed)
        assertTrue(peak in 2..StationAvailabilityChecks.CONCURRENCY)
    }
}
