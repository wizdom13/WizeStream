package org.schabi.newpipe.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class HistoryContentCategoryTest {
    @Test
    fun bandcampTracksAreClassifiedWithoutTreatingGenreAsContentType() {
        val bandcamp = ServiceList.Bandcamp.serviceId
        val youtube = ServiceList.YouTube.serviceId
        assertEquals("TRACKS", HistoryContentCategory.fromStream(bandcamp, StreamType.AUDIO_STREAM, "jazz"))
        assertEquals("TRACKS", HistoryContentCategory.fromStream(bandcamp, StreamType.AUDIO_STREAM, null))
        assertNull(HistoryContentCategory.fromStream(bandcamp, StreamType.VIDEO_STREAM, "jazz"))
        assertNull(HistoryContentCategory.fromStream(youtube, StreamType.AUDIO_STREAM, "jazz"))
        assertEquals("PODCASTS", HistoryContentCategory.fromStream(youtube, StreamType.AUDIO_STREAM, "Podcast"))
        assertEquals("TRACKS", HistoryContentCategory.fromStream(youtube, StreamType.VIDEO_STREAM, null, true))
        val track = StreamInfoItem(bandcamp, "https://example.bandcamp.com/track/song", "Song", StreamType.AUDIO_STREAM)
        assertEquals("TRACKS", StreamEntity(track).contentCategory)
    }

    @Test
    fun trustsOnlyExplicitProviderCategories() {
        assertEquals("TRACKS", HistoryContentCategory.fromProvider("Track"))
        assertEquals("PODCASTS", HistoryContentCategory.fromProvider("Podcast Episode"))
        assertEquals("COURSES", HistoryContentCategory.fromProvider("course"))
        assertNull(HistoryContentCategory.fromProvider("Music"))
        assertNull(HistoryContentCategory.fromProvider("Education"))
        assertNull(HistoryContentCategory.fromProvider("some podcast maybe"))
        assertNull(HistoryContentCategory.fromProvider(null))
    }
}
