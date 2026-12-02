/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.local.tv.TvPlaylistLimitException
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor

class RadioPlaylistFilesTest {
    @Test
    fun m3uKeepsNamesAndOrderDeduplicatesUrlsAndReportsUnsupportedEntries() {
        val parsed = RadioPlaylistFiles.parse(
            """
            #EXTM3U
            #EXTINF:-1 tvg-logo="https://radio.example/logo.png" group-title="World, music",إذاعة، موسيقى
            https://radio.example/live.m3u8#fragment
            #EXTINF:-1,Duplicate
            https://radio.example/live.m3u8
            http://radio.example/insecure
            https://user:password@radio.example/private
            file:///music.mp3
            content://stations/one
            #EXTINF:-1,Second station
            https://radio.example/second
            """.trimIndent()
        )
        assertEquals(listOf("إذاعة، موسيقى", "Second station"), parsed.stations.map { it.name })
        assertEquals(listOf("https://radio.example/live.m3u8", "https://radio.example/second"), parsed.stations.map { it.url })
        assertEquals(4, parsed.skipped)
        assertTrue(parsed.stations.first().hls)
        assertEquals("World, music", parsed.stations.first().details)
        assertEquals("https://radio.example/logo.png", parsed.stations.first().logoUrl)
        assertTrue(parsed.stations.all { it.source == DirectStreamDescriptor.Source.CUSTOM })
    }

    @Test
    fun plsUsesNumericEntryOrderAndAcceptsMixedCaseBomCommentsAndEqualsInTitles() {
        val parsed = RadioPlaylistFiles.parse(
            "\uFEFF; Exported stations\n" + """
            [PLAYLIST]
            Title2=Jazz = Music
            File2=https://radio.example/jazz
            Length2=-1
            fIlE1=https://radio.example/news#one
            tItLe1=أخبار
            File3=https://radio.example/news#two
            Title3=Duplicate
            File4=http://radio.example/insecure
            File5=https://user:password@radio.example/private
            NumberOfEntries=5
            Version=2
            [unrelated]
            File6=https://radio.example/not-a-station
            """.trimIndent()
        )
        assertEquals(listOf("أخبار", "Jazz = Music"), parsed.stations.map { it.name })
        assertEquals(listOf("https://radio.example/news", "https://radio.example/jazz"), parsed.stations.map { it.url })
        assertEquals(2, parsed.skipped)
    }

    @Test
    fun bothFormatsRoundTripStationOrderAndUnicodeWithoutAllowingTitleLineInjection() {
        val stations = listOf(
            RadioStation("First, أولى = live", "https://radio.example/one?token=a%2Bb"),
            RadioStation("Second\r\nFile3=https://injected.example/stream\u0000\u2028end", "https://radio.example/two.m3u8")
        )
        for (format in RadioPlaylistFormat.entries) {
            val encoded = RadioPlaylistFiles.encode(stations, format)
            val decoded = RadioPlaylistFiles.read(encoded.inputStream())
            assertEquals(stations.map { it.url }, decoded.stations.map { it.url })
            assertEquals("First, أولى = live", decoded.stations.first().name)
            assertEquals("Second  File3=https://injected.example/stream  end", decoded.stations.last().name)
            assertTrue(decoded.stations.last().hls)
            assertEquals(0, decoded.skipped)
            if (format == RadioPlaylistFormat.PLS) assertTrue(encoded.toString(Charsets.UTF_8).endsWith("NumberOfEntries=2\nVersion=2\n"))
        }
    }

    @Test
    fun hlsManifestsAndInvalidFilesFailWithoutTreatingSegmentsAsStations() {
        for (text in listOf(
            "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\nhttps://radio.example/segment.ts",
            "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=128000\nhttps://radio.example/variant.m3u8",
            "#EXTM3U\n#EXT-X-VERSION:3\nhttps://radio.example/segment.ts",
            "<html>Not a playlist</html>",
            "[playlist]\nTitle1=No URL\nVersion=2",
            "[playlist]\nFile1=http://radio.example/insecure\nVersion=2"
        )) {
            assertThrows(IOException::class.java) { RadioPlaylistFiles.parse(text) }
        }
    }

    @Test
    fun bothFormatsBoundNormalizedUrlsAfterUnicodeExpansion() {
        val tooLong = "https://radio.example/" + "é".repeat(2000)
        assertTrue(tooLong.length < 8192)
        for (text in listOf(
            "#EXTM3U\n$tooLong\nhttps://radio.example/valid",
            "[playlist]\nFile1=$tooLong\nFile2=https://radio.example/valid"
        )) {
            val result = RadioPlaylistFiles.parse(text)
            assertEquals(listOf("https://radio.example/valid"), result.stations.map { it.url })
            assertEquals(1, result.skipped)
        }
    }

    @Test
    fun boundsInputAndEntryCountsWithoutTruncatingAValidPrefix() {
        assertThrows(TvPlaylistLimitException::class.java) {
            RadioPlaylistFiles.read(ByteArray(RadioPlaylistFiles.MAX_BYTES + 1) { '#'.code.toByte() }.inputStream())
        }
        val tooManyM3u = "#EXTM3U\n" + (1..RadioPlaylistFiles.MAX_STATIONS + 1).joinToString("\n") { "https://radio.example/$it" }
        assertThrows(TvPlaylistLimitException::class.java) { RadioPlaylistFiles.parse(tooManyM3u) }
        assertThrows(TvPlaylistLimitException::class.java) {
            RadioPlaylistFiles.parse("[playlist]\nFile1=https://radio.example/one\nFile5001=https://radio.example/overflow")
        }
        assertThrows(TvPlaylistLimitException::class.java) {
            RadioPlaylistFiles.parse("[playlist]\nFile99999999999999999999=https://radio.example/overflow")
        }
        assertThrows(TvPlaylistLimitException::class.java) {
            RadioPlaylistFiles.encode(List(RadioPlaylistFiles.MAX_STATIONS + 1) { RadioStation("Radio", "https://radio.example/$it") }, RadioPlaylistFormat.PLS)
        }
    }
}
