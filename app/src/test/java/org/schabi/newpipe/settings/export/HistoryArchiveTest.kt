package org.schabi.newpipe.settings.export

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryArchiveTest {
    @Test
    fun jsonRoundTripPreservesUnicodeTimestampsAndRepeatCounts() {
        val archive = HistoryArchive(
            watches = listOf(ArchivedWatch(0, "https://example.com/watch", "درس, \"one\"\nTwo", "VIDEO_STREAM", 120, "Teacher", 123456789, 3)),
            searches = listOf(ArchivedSearch(1, "space & time", 123456790))
        )
        assertEquals(archive, HistoryArchiveCodec.decode(HistoryArchiveCodec.encode(archive).byteInputStream()))
    }

    @Test
    fun jsonRoundTripPreservesManuallyMarkedRemoteAndLocalItemsWithZeroViews() {
        val archive = HistoryArchive(
            watches = listOf(
                ArchivedWatch(0, "https://example.com/marked", "Marked video", "VIDEO_STREAM", 120, "Creator", 123456789, 0),
                ArchivedWatch(-1, "content://media/external/audio/media/42", "Marked local track", "AUDIO_STREAM", 180, "Artist", 123456790, 0, sourceType = "LOCAL")
            )
        )

        assertEquals(archive, HistoryArchiveCodec.decode(HistoryArchiveCodec.encode(archive).byteInputStream()))
    }

    @Test
    fun repeatCountValidationKeepsItsUpperBoundAndNamesTheInvalidFieldWithoutPrivateData() {
        val watch = ArchivedWatch(0, "https://private.example/item", "Private title", "VIDEO_STREAM", 120, "Private creator", 123456789, 1_000_000)
        val archive = HistoryArchive(watches = listOf(watch))
        val validJson = HistoryArchiveCodec.encode(archive)
        assertEquals(archive, HistoryArchiveCodec.decode(validJson.byteInputStream()))

        for (count in listOf(-1L, 1_000_001L, Long.MAX_VALUE)) {
            val invalid = archive.copy(watches = listOf(watch.copy(repeatCount = count)))
            val exportError = assertThrows(IllegalArgumentException::class.java) { HistoryArchiveCodec.encode(invalid) }
            assertTrue(exportError.message.orEmpty().contains("repeat count"))
            assertFalse(exportError.message.orEmpty().contains(watch.url))
            assertFalse(exportError.message.orEmpty().contains(watch.title))

            val invalidJson = validJson.replace("\"repeatCount\":1000000", "\"repeatCount\":$count")
            assertThrows(IllegalArgumentException::class.java) { HistoryArchiveCodec.decode(invalidJson.byteInputStream()) }
        }
    }

    @Test
    fun radioSongsRoundTripAndRejectInsecureStationUrls() {
        val song = ArchivedWatch(-2, "https://radio.example/live#wizestream-track=id", "Song", "AUDIO_LIVE_STREAM", -1, "Station", 123456789, 1, sourceType = "RADIO")
        val archive = HistoryArchive(watches = listOf(song))
        assertEquals(archive, HistoryArchiveCodec.decode(HistoryArchiveCodec.encode(archive).byteInputStream()))
        assertThrows(IllegalArgumentException::class.java) {
            HistoryArchiveCodec.encode(archive.copy(watches = listOf(song.copy(url = "http://radio.example/live"))))
        }
    }

    @Test
    fun liveTvChannelsRoundTripWithTheirPlaybackMetadataAndZeroViews() {
        val archive = HistoryArchive(watches = listOf(liveTvChannel().copy(repeatCount = 0)))

        assertEquals(archive, HistoryArchiveCodec.decode(HistoryArchiveCodec.encode(archive).byteInputStream()))
    }

    @Test
    fun liveTvArchivesRejectIncorrectServiceIdsAndUnsupportedPlaybackUrls() {
        val channel = liveTvChannel()
        val invalidChannels = listOf(-2, -1, 0).map { channel.copy(serviceId = it) } +
            listOf(
                "http://tv.example/live",
                "content://tv.example/live",
                "https://user:secret@tv.example/live",
                "not a URL"
            ).map { channel.copy(url = it) } + channel.copy(sourceType = "REMOTE")
        val rawJson = Json { encodeDefaults = true }

        invalidChannels.forEach { invalid ->
            val archive = HistoryArchive(watches = listOf(invalid))
            assertThrows(IllegalArgumentException::class.java) { HistoryArchiveCodec.encode(archive) }
            assertThrows(IllegalArgumentException::class.java) {
                HistoryArchiveCodec.decode(rawJson.encodeToString(archive).byteInputStream())
            }
        }
    }

    @Test
    fun rejectsUnrelatedFilesFutureVersionsAndInvalidRecords() {
        listOf("{}", "{\"format\":\"wizestream-history\",\"version\":2}").forEach { text ->
            assertThrows(IllegalArgumentException::class.java) { HistoryArchiveCodec.decode(text.byteInputStream()) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            HistoryArchiveCodec.encode(HistoryArchive(searches = listOf(ArchivedSearch(0, "", -1))))
        }
    }

    @Test
    fun csvEscapesQuotesNewlinesAndSpreadsheetFormulas() {
        val csv = HistoryArchiveCodec.csv(HistoryArchive(searches = listOf(ArchivedSearch(0, "=SUM(1,2)\n\"quoted\"", 0))))
        assertTrue(csv.contains("\"'=SUM(1,2)\n\"\"quoted\"\"\""))
        assertTrue(csv.contains("1970-01-01T00:00:00Z"))
    }

    private fun liveTvChannel() = ArchivedWatch(
        -3, "https://tv.example/play?token=channel", "World News", "LIVE_STREAM", -1,
        "News & culture", 123456789, 2, "https://tv.example/logo.png", "LIVE_TV", "application/x-mpegURL"
    )
}
