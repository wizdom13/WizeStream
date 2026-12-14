package org.schabi.newpipe.player.autoplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.playqueue.PlayQueueItem

class AutoplayCandidatesTest {
    private fun source() = StreamInfo(0, "source", "https://example.org/source", "Acoustic guitar lesson").apply {
        duration = 240
        streamType = StreamType.VIDEO_STREAM
        uploaderUrl = "https://example.org/artist"
    }

    private fun item(id: String, title: String, length: Long) = StreamInfoItem(0, "https://example.org/$id", title, StreamType.VIDEO_STREAM).apply { duration = length }

    @Test
    fun contextualRankingRejectsVeryLongVideosAndPrefersMatchingTopics() {
        val long = item("long", "Acoustic guitar documentary", 7_200)
        val unrelated = item("other", "Cooking dinner", 240)
        val match = item("match", "Acoustic guitar chords", 260)
        val ranked = AutoplayCandidates.rank(source(), listOf(long, unrelated, match), emptyList(), false)
        assertEquals(listOf(match, unrelated), ranked)
    }

    @Test
    fun duplicateMembershipAndUpcomingCandidatesAreExcluded() {
        val duplicate = item("duplicate", "Guitar", 240)
        val members = item("members", "Guitar", 240).apply { setRequiresMembership(true) }
        val upcoming = item("upcoming", "Guitar", 240).apply { upcomingStatus = true }
        val short = item("short", "Guitar", 30).apply { isShortFormContent = true }
        val ranked = AutoplayCandidates.rank(
            source(),
            listOf(duplicate, members, upcoming, short),
            listOf(PlayQueueItem(duplicate)),
            false
        )
        assertTrue(ranked.isEmpty())
    }
}
