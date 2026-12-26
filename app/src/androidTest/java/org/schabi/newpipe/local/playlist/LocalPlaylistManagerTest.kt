package org.schabi.newpipe.local.playlist

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.playlist.model.PlaylistEntity
import org.schabi.newpipe.database.playlist.model.PlaylistStreamEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.testUtil.TestDatabase
import org.schabi.newpipe.testUtil.TrampolineSchedulerRule

class LocalPlaylistManagerTest {
    @Test
    fun pickerShowsProfileCountsAndServiceScopedDuplicatesBeforeReactiveBadges() {
        val profile = "picker"
        val url = "https://example.org/shared"
        fun stream(service: Int) = database.streamDAO().insert(
            StreamEntity(serviceId = service, url = url, title = "Test", streamType = StreamType.VIDEO_STREAM, duration = 60, uploader = "Creator")
        )
        val first = stream(0)
        val second = stream(1)
        fun playlist(name: String, owner: String = profile) = database.playlistDAO().insert(
            PlaylistEntity(name = name, isThumbnailPermanent = false, thumbnailStreamId = first, displayIndex = 0, profileId = owner)
        )
        val mixed = playlist("B")
        val empty = playlist("A")
        val single = playlist("C")
        playlist("Private", "other")
        val dao = database.playlistStreamDAO()
        dao.insertAllForProfile(profile, mixed, listOf(PlaylistStreamEntity(mixed, first, 0), PlaylistStreamEntity(mixed, first, 1), PlaylistStreamEntity(mixed, second, 2)))
        dao.insertAllForProfile(profile, single, listOf(PlaylistStreamEntity(single, second, 0)))
        val picker = LocalPlaylistManager(database, profile).getPlaylistDuplicates(0, url).test()
        try {
            picker.awaitCount(2).assertNoErrors()
            val initial = picker.values().first()
            assertEquals(listOf(empty, mixed, single), initial.map { it.uid })
            assertEquals(listOf(0L, 3L, 1L), initial.map { it.streamCount })
            assertEquals(listOf(0L, 2L, 0L), initial.map { it.timesStreamIsContained })
            assertTrue(initial.all { it.serviceIdsCsv == null })
            val complete = picker.values()[1]
            assertEquals(initial, complete)
            assertEquals(setOf("0", "1"), complete[1].serviceIdsCsv!!.split(',').toSet())
            assertEquals("1", complete[2].serviceIdsCsv)
            dao.insertAllForProfile(profile, empty, listOf(PlaylistStreamEntity(empty, first, 0)))
            picker.awaitCount(3).assertNoErrors()
            assertEquals(1L, picker.values().last().first().timesStreamIsContained)
        } finally {
            picker.cancel()
        }
    }

    private lateinit var manager: LocalPlaylistManager
    private lateinit var database: AppDatabase

    @get:Rule
    val trampolineScheduler = TrampolineSchedulerRule()

    @Before
    fun setup() {
        database = TestDatabase.createReplacingNewPipeDatabase()
        manager = LocalPlaylistManager(database)
    }

    @After
    fun cleanUp() {
        TestDatabase.closeReplacingNewPipeDatabase(database)
    }

    @Test
    fun orderedAndDistinctPlaylistReadsKeepDuplicateOccurrencesAndProfileProgress() {
        val profile = "playlist-reader-profile"
        val other = "playlist-reader-other"
        val first = database.streamDAO().insert(
            StreamEntity(
                serviceId = 0,
                url = "https://example.org/first",
                title = "First",
                streamType = StreamType.VIDEO_STREAM,
                duration = 60,
                uploader = "Channel"
            )
        )
        val second = database.streamDAO().insert(
            StreamEntity(
                serviceId = 0,
                url = "https://example.org/second",
                title = "Second",
                streamType = StreamType.VIDEO_STREAM,
                duration = 90,
                uploader = "Channel"
            )
        )
        val playlist = database.playlistDAO().insert(
            PlaylistEntity(
                name = "Playlist",
                isThumbnailPermanent = false,
                thumbnailStreamId = first,
                displayIndex = 0,
                profileId = profile
            )
        )
        val otherPlaylist = database.playlistDAO().insert(
            PlaylistEntity(
                name = "Other",
                isThumbnailPermanent = false,
                thumbnailStreamId = first,
                displayIndex = 0,
                profileId = other
            )
        )
        val dao = database.playlistStreamDAO()
        dao.insertAllForProfile(
            profile,
            playlist,
            listOf(
                PlaylistStreamEntity(playlist, second, 5),
                PlaylistStreamEntity(playlist, first, 1),
                PlaylistStreamEntity(playlist, first, 9)
            )
        )
        dao.insertAllForProfile(other, otherPlaylist, listOf(PlaylistStreamEntity(otherPlaylist, first, 0)))
        database.streamStateDAO().insert(StreamStateEntity(first, 10_000L, profile))
        database.streamStateDAO().insert(StreamStateEntity(first, 44_000L, other))
        database.streamStateDAO().insert(StreamStateEntity(second, 55_000L, other))

        val rows = dao.getOrderedStreamsOfForProfile(profile, playlist).blockingFirst()
        assertEquals(listOf(first, second, first), rows.map { it.streamId })
        assertEquals(listOf(1, 5, 9), rows.map { it.joinIndex })
        assertEquals(listOf(10_000L, 0L, 10_000L), rows.map { it.progressMillis })
        val distinct = dao.getStreamsWithoutDuplicatesForProfile(profile, playlist).blockingFirst()
        assertEquals(listOf(first, second), distinct.map { it.streamId })
        assertEquals(listOf(1, 5), distinct.map { it.joinIndex })
        assertEquals(listOf(10_000L, 0L), distinct.map { it.progressMillis })
        assertTrue(dao.getOrderedStreamsOfForProfile(other, playlist).blockingFirst().isEmpty())
        assertTrue(dao.getStreamsWithoutDuplicatesForProfile(other, playlist).blockingFirst().isEmpty())
        assertEquals(44_000L, dao.getOrderedStreamsOfForProfile(other, otherPlaylist).blockingFirst().single().progressMillis)
    }

    @Test
    fun createPlaylist() {
        val NEWPIPE_URL = "https://newpipe.net/"
        val stream = StreamEntity(
            serviceId = 1,
            url = NEWPIPE_URL,
            title = "title",
            streamType = StreamType.VIDEO_STREAM,
            duration = 1,
            uploader = "uploader",
            uploaderUrl = NEWPIPE_URL
        )

        val result = manager.createPlaylist("name", listOf(stream))

        // This should not behave like this.
        // Currently list of all stream ids is returned instead of playlist id
        result.test().await().assertValue(listOf(1L))
    }

    @Test
    fun createPlaylist_emptyPlaylistMustReturnEmpty() {
        val result = manager.createPlaylist("name", emptyList())

        // This should not behave like this.
        // It should throw an error because currently the result is null
        result.test().await().assertComplete()
        manager.playlists.test().awaitCount(1).assertValue(emptyList())
    }

    @Test()
    fun createPlaylist_nonExistentStreamsAreUpserted() {
        val stream = StreamEntity(
            serviceId = 1,
            url = "https://newpipe.net/",
            title = "title",
            streamType = StreamType.VIDEO_STREAM,
            duration = 1,
            uploader = "uploader",
            uploaderUrl = "https://newpipe.net/"
        )
        database.streamDAO().insert(stream)
        val upserted = StreamEntity(
            serviceId = 1,
            url = "https://newpipe.net/2",
            title = "title2",
            streamType = StreamType.VIDEO_STREAM,
            duration = 1,
            uploader = "uploader",
            uploaderUrl = "https://newpipe.net/"
        )

        val result = manager.createPlaylist("name", listOf(stream, upserted))

        result.test().await().assertComplete()
        database.streamDAO().getAll().test().awaitCount(1).assertValue(listOf(stream, upserted))
    }
}
