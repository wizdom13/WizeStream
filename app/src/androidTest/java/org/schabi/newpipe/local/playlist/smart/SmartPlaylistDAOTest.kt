/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.playlist.smart

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.learning.model.LearningNoteEntity
import org.schabi.newpipe.database.playlist.model.PlaylistEntity
import org.schabi.newpipe.database.playlist.model.PlaylistStreamEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.extractor.stream.StreamType

@RunWith(AndroidJUnit4::class)
class SmartPlaylistDAOTest {
    // These are snapshot assertions. Finish Room's invalidation and observation work on
    // the test thread so a queued requery cannot race the in-memory database close.
    private val database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
        .allowMainThreadQueries()
        .setQueryExecutor { it.run() }
        .setTransactionExecutor { it.run() }
        .build()
    private val owner = "00000000-0000-0000-0000-000000000000"
    private val other = "00000000-0000-0000-0000-000000000001"

    @After fun close() = database.close()

    private fun add(title: String, profile: String = owner, duration: Long = 600): Long {
        val id = database.streamDAO().insert(StreamEntity(serviceId = 0, url = "https://example.com/$title", title = title, streamType = StreamType.VIDEO_STREAM, duration = duration, uploader = "Teacher"))
        val playlist = database.playlistDAO().insert(PlaylistEntity(name = title, isThumbnailPermanent = false, thumbnailStreamId = id, displayIndex = 0, profileId = profile))
        database.playlistStreamDAO().insert(PlaylistStreamEntity(playlist, id, 0))
        return id
    }

    private fun matches(watch: Int = 0, seconds: Long = 0, keyword: String = "") = database.smartPlaylistDAO()
        .observe(owner, watch, seconds, keyword, true, emptyList(), false).blockingFirst().map { it.stream.uid }

    @Test fun excludesAnotherProfilesLibraryAndPlaybackState() {
        val own = add("Own")
        add("Foreign", other)
        database.streamStateDAO().insert(StreamStateEntity(own, 600_000, other))
        assertEquals(listOf(own), matches(watch = 1))
    }

    @Test fun partiallyWatchedRuleChangesAfterCompletion() {
        val id = add("Lesson")
        database.streamStateDAO().insert(StreamStateEntity(id, 100_000, owner))
        assertEquals(listOf(id), matches(watch = 2))
        database.streamStateDAO().update(StreamStateEntity(id, 600_000, owner))
        assertEquals(emptyList<Long>(), matches(watch = 2))
    }

    @Test fun durationAndLiteralKeywordRulesCombine() {
        val short = add("100% tutorial", duration = 60)
        add("Long tutorial", duration = 3600)
        assertEquals(listOf(short), matches(seconds = 120, keyword = "%"))
        assertEquals(listOf(short), matches(seconds = 120, keyword = "TUTORIAL"))
    }

    @Test fun selectedUnknownChannelNeverBroadensToAllChannels() {
        add("Lesson")
        val result = database.smartPlaylistDAO().observe(owner, 0, 0, "", false, listOf(999), false).blockingFirst()
        assertEquals(0, result.size)
    }

    @Test fun noteCollectionGroupsByVideoAndUpdatesAfterTheLastDeletion() {
        val a = add("First")
        val b = add("Second")
        val foreign = add("Other library", other)
        val notes = database.learningNoteDAO()
        fun note(id: String, stream: Long, updated: Long) = notes.upsert(LearningNoteEntity(id, stream, 0, "Text", 0, updated))
        fun results() = database.smartPlaylistDAO().videosWithNotes(owner, false).blockingFirst().map { it.stream.uid }
        assertEquals(emptyList<Long>(), results())
        note("a", a, 1)
        note("b", b, 2)
        note("again", a, 3)
        note("foreign", foreign, 4)
        database.streamStateDAO().insert(StreamStateEntity(a, 10_000, other))
        assertEquals(listOf(a, b), results())
        assertEquals(null, database.smartPlaylistDAO().videosWithNotes(owner, false).blockingFirst().first().stateProgressMillis)
        notes.delete("again")
        assertEquals(listOf(b, a), results())
        notes.delete("a")
        assertEquals(listOf(b), results())
    }

    @Test fun personalCollectionKeepsUnbookmarkedVideosWithoutWatchHistory() {
        val id = database.streamDAO().insert(StreamEntity(serviceId = 0, url = "https://example.com/single", title = "Single", streamType = StreamType.VIDEO_STREAM, duration = 600, uploader = "Teacher"))
        database.learningNoteDAO().upsert(LearningNoteEntity("single", id, 0, "Text", 0, 1))
        assertEquals(id, database.smartPlaylistDAO().videosWithNotes(owner, true).blockingFirst().single().stream.uid)
        assertEquals(emptyList<Long>(), database.smartPlaylistDAO().videosWithNotes(other, false).blockingFirst().map { it.stream.uid })
    }
}
