/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.bookmark

import android.app.Application
import android.view.View
import android.widget.TextView
import androidx.room.Room
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.playlist.PlaylistMetadataEntry
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.database.playlist.model.PlaylistEntity
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity
import org.schabi.newpipe.database.playlist.model.PlaylistStreamEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.LibraryServiceScope
import org.schabi.newpipe.local.playlist.PlaylistMetadataSnapshots

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PlaylistServiceFilterTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var database: AppDatabase
    private var sequence = 0
    private val profile = "playlist-scope-a"
    private val podcasts = ServiceList.Podcasts.serviceId

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun metadataQueryAndInitialSnapshotDeriveEveryProviderWithoutChangingCountsOrOrder() {
        val youtube = stream(0)
        val podcast = stream(podcasts)
        val youtubeOnly = playlist("Video", listOf(youtube))
        val podcastOnly = playlist("Podcast", listOf(podcast))
        val mixed = playlist("Mixed", listOf(youtube, podcast, youtube))
        val empty = playlist("Empty", emptyList())
        playlist("Other profile", listOf(podcast), "playlist-scope-b")

        val rows = database.playlistStreamDAO().getPlaylistMetadataForProfile(profile).blockingFirst()
        val snapshot = PlaylistMetadataSnapshots.local(database, profile).blockingFirst()
        assertEquals(listOf(youtubeOnly, podcastOnly, mixed, empty), rows.map { it.uid })
        assertEquals(rows.map { it.uid to PlaylistServiceFilter.services(it) }, snapshot.map { it.uid to PlaylistServiceFilter.services(it) })
        assertEquals(listOf(1L, 1L, 3L, 0L), rows.map { it.streamCount })
        assertEquals(listOf(setOf(0), setOf(podcasts), setOf(0, podcasts), emptySet<Int>()), rows.map(PlaylistServiceFilter::services))
        assertEquals(listOf(youtubeOnly, mixed), rows.filter { PlaylistServiceFilter.includes(it, 0) }.map { it.uid })
        assertEquals(listOf(podcastOnly, mixed), rows.filter { PlaylistServiceFilter.includes(it, podcasts) }.map { it.uid })
        assertTrue(rows.none { PlaylistServiceFilter.includes(it, 3) })
        assertEquals(rows, rows.filter { PlaylistServiceFilter.includes(it, LibraryServiceScope.ALL_SERVICES) })
        assertEquals(listOf(youtube, podcast, youtube), database.playlistStreamDAO().getOrderedStreamsDirectForProfile(profile, mixed).map { it.uid })
        assertEquals(listOf(0L, 1L, 2L, 3L), database.playlistDAO().getAllDirectForProfile(profile).map { it.displayIndex })
    }

    @Test
    fun replacingAnEntryUpdatesScopeEvenWhenTitleCoverAndCountStayTheSame() {
        val first = stream(0)
        val second = stream(0)
        val podcast = stream(podcasts)
        val id = playlist("Changing providers", listOf(first, second))
        val updates = PlaylistMetadataSnapshots.local(database, profile).test()
        try {
            updates.awaitCount(1).assertNoErrors()
            database.runInTransaction {
                database.playlistStreamDAO().deleteBatchForProfile(profile, id)
                database.playlistStreamDAO().insertAllForProfile(profile, id, listOf(PlaylistStreamEntity(id, first, 0), PlaylistStreamEntity(id, podcast, 1)))
            }
            updates.awaitCount(2).assertNoErrors()
            val before = updates.values().first().single()
            val after = updates.values().last().single()
            assertEquals(setOf(0), PlaylistServiceFilter.services(before))
            assertEquals(setOf(0, podcasts), PlaylistServiceFilter.services(after))
            assertEquals(before.streamCount, after.streamCount)
            assertEquals(before.thumbnailStreamId, after.thumbnailStreamId)
            assertEquals(before.displayIndex, after.displayIndex)
        } finally {
            updates.cancel()
        }
    }

    @Test
    fun remotePlaylistsAndNoteResultsFollowTheirActualProvider() {
        val remote = PlaylistRemoteEntity(serviceId = podcasts, orderingName = "Show", url = "https://example.org/show", thumbnailUrl = null, uploader = "Author", streamCount = null, profileId = profile)
        val note = PlaylistStreamEntry(StreamEntity(serviceId = 0, url = "https://example.org/video", title = "Video", streamType = StreamType.VIDEO_STREAM, duration = 60, uploader = "Author"), 0, 7, 0)
        assertTrue(PlaylistServiceFilter.includes(remote, podcasts))
        assertFalse(PlaylistServiceFilter.includes(remote, 0))
        assertTrue(PlaylistServiceFilter.includes(note, 0))
        assertFalse(PlaylistServiceFilter.includes(note, podcasts))
        assertTrue(PlaylistServiceFilter.includes(note, LibraryServiceScope.ALL_SERVICES))
    }

    @Test
    fun recycledPlaylistLabelsOnlyIdentifyActualMixedProviderLists() {
        val view = TextView(context)
        val item = PlaylistMetadataEntry(1, "Mixed", null, 0, false, -1, 2)
        item.serviceIdsCsv = "0,$podcasts,0"
        PlaylistServiceFilter.bindMixedLabel(view, item)
        assertEquals(View.VISIBLE, view.visibility)
        assertEquals(context.getString(R.string.playlist_services_mixed), view.text)
        item.serviceIdsCsv = "$podcasts"
        PlaylistServiceFilter.bindMixedLabel(view, item)
        assertEquals(View.INVISIBLE, view.visibility)
        assertEquals("", view.text)
    }

    private fun stream(serviceId: Int): Long = database.streamDAO().insert(
        StreamEntity(serviceId = serviceId, url = "https://example.org/item/${sequence++}", title = "Episode", streamType = StreamType.AUDIO_STREAM, duration = 60, uploader = "Show")
    )

    private fun playlist(name: String, streams: List<Long>, owner: String = profile): Long {
        val index = database.playlistDAO().getAllDirectForProfile(owner).size.toLong()
        val id = database.playlistDAO().insert(PlaylistEntity(name = name, isThumbnailPermanent = false, thumbnailStreamId = streams.firstOrNull() ?: -1, displayIndex = index, profileId = owner))
        database.playlistStreamDAO().insertAllForProfile(owner, id, streams.mapIndexed { position, streamId -> PlaylistStreamEntity(id, streamId, position) })
        return id
    }
}
