/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.sync

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.libp2p.core.crypto.KeyType
import io.libp2p.core.crypto.generateKeyPair
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.history.model.SearchHistoryEntry
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.learning.model.LearningNoteEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(AndroidJUnit4::class)
class RoomHistorySyncStoreTest {
    private lateinit var phoneDatabase: AppDatabase
    private lateinit var tabletDatabase: AppDatabase

    @Before
    fun setUp() {
        phoneDatabase = newDatabase()
        tabletDatabase = newDatabase()
    }

    @After
    fun tearDown() {
        phoneDatabase.close()
        tabletDatabase.close()
    }

    @Test
    fun watchHistoryAndLaterRewindConvergeThroughRoomStores() {
        val phoneStore = RoomHistorySyncStore(phoneDatabase, newPeerId())
        val tabletStore = RoomHistorySyncStore(tabletDatabase, newPeerId())
        val phone = HistorySyncEngine(phoneStore)
        val tablet = HistorySyncEngine(tabletStore)
        val phoneStreamId = phoneDatabase.streamDAO().upsert(testStream())
        phoneDatabase.streamHistoryDAO().insert(
            StreamHistoryEntity(
                streamUid = phoneStreamId,
                accessDate = dateTime(1_000),
                repeatCount = 2
            )
        )
        phoneDatabase.streamStateDAO().upsert(
            StreamStateEntity(phoneStreamId, 90_000)
        )

        synchronize(
            HistorySyncCategory.WATCH,
            phone,
            phoneStore,
            tablet,
            tabletStore
        )

        val tabletStream = requireNotNull(
            tabletDatabase.streamDAO().getStreamDirect(SERVICE_ID, STREAM_URL)
        )
        assertEquals(
            2L,
            tabletDatabase.streamHistoryDAO().getAllDirect().single().repeatCount
        )
        assertEquals(
            90_000L,
            tabletDatabase.streamStateDAO().getAllDirect().single().progressMillis
        )

        tabletStore.recordProgress(
            tabletStream.uid,
            progressMillis = 12_000,
            updatedAtEpochMillis = 2_000
        )
        tabletDatabase.streamStateDAO().upsert(
            StreamStateEntity(tabletStream.uid, 12_000)
        )
        synchronize(
            HistorySyncCategory.WATCH,
            tablet,
            tabletStore,
            phone,
            phoneStore
        )

        assertEquals(
            12_000L,
            phoneDatabase.streamStateDAO().getAllDirect().single().progressMillis
        )
        assertEquals(
            12_000L,
            tabletDatabase.streamStateDAO().getAllDirect().single().progressMillis
        )

        tabletStore.recordWatchAllDelete()
        tabletDatabase.streamHistoryDAO().deleteAll()
        synchronize(
            HistorySyncCategory.WATCH,
            tablet,
            tabletStore,
            phone,
            phoneStore
        )

        assertTrue(phoneDatabase.streamHistoryDAO().getAllDirect().isEmpty())
        assertEquals(
            12_000L,
            phoneDatabase.streamStateDAO().getAllDirect().single().progressMillis
        )

        tabletStore.recordProgressAllDelete()
        tabletDatabase.streamStateDAO().deleteAll()
        synchronize(
            HistorySyncCategory.WATCH,
            tablet,
            tabletStore,
            phone,
            phoneStore
        )

        assertTrue(phoneDatabase.streamStateDAO().getAllDirect().isEmpty())
        assertTrue(tabletDatabase.streamStateDAO().getAllDirect().isEmpty())
    }

    @Test
    fun localMediaHistoryStaysDeviceLocalAndDoesNotBlockRemoteSynchronization() {
        val phoneStore = RoomHistorySyncStore(phoneDatabase, newPeerId())
        val tabletStore = RoomHistorySyncStore(tabletDatabase, newPeerId())
        val phone = HistorySyncEngine(phoneStore)
        val tablet = HistorySyncEngine(tabletStore)
        val localStreamId = phoneDatabase.streamDAO().upsert(localMediaStream())
        val remoteStreamId = phoneDatabase.streamDAO().upsert(testStream())
        phoneDatabase.streamHistoryDAO().insertAll(
            listOf(
                StreamHistoryEntity(localStreamId, dateTime(1_000), 1),
                StreamHistoryEntity(remoteStreamId, dateTime(2_000), 2)
            )
        )
        phoneDatabase.streamStateDAO().upsert(StreamStateEntity(localStreamId, 15_000))
        phoneDatabase.streamStateDAO().upsert(StreamStateEntity(remoteStreamId, 90_000))

        phoneStore.recordWatchEvent(localStreamId, 3_000, 1)
        phoneStore.recordProgress(localStreamId, 20_000, 3_000)
        phoneStore.recordWatchStreamDelete(localStreamId)

        synchronize(
            HistorySyncCategory.WATCH,
            phone,
            phoneStore,
            tablet,
            tabletStore
        )

        assertEquals(
            listOf(SERVICE_ID),
            tabletDatabase.streamDAO().getAll().blockingFirst().map(StreamEntity::serviceId)
        )
        assertNull(
            tabletDatabase.streamDAO().getStreamDirect(LOCAL_SERVICE_ID, LOCAL_STREAM_URL)
        )
        assertEquals(2L, tabletDatabase.streamHistoryDAO().getAllDirect().single().repeatCount)
        assertEquals(90_000L, tabletDatabase.streamStateDAO().getAllDirect().single().progressMillis)

        assertTrue(phoneDatabase.streamHistoryDAO().getLatestEntry(localStreamId) != null)
        assertTrue(phoneDatabase.streamStateDAO().getAllDirect().any { it.streamUid == localStreamId })
        phoneDatabase.streamHistoryDAO().deleteStreamHistory(localStreamId)
        phoneDatabase.streamStateDAO().deleteState(localStreamId)
        assertNull(phoneDatabase.streamHistoryDAO().getLatestEntry(localStreamId))
        assertTrue(phoneDatabase.streamStateDAO().getAllDirect().none { it.streamUid == localStreamId })
    }

    @Test
    fun searchEventsAndDeletionTombstonesConvergeThroughRoomStores() {
        val phoneStore = RoomHistorySyncStore(phoneDatabase, newPeerId())
        val tabletStore = RoomHistorySyncStore(tabletDatabase, newPeerId())
        val phone = HistorySyncEngine(phoneStore)
        val tablet = HistorySyncEngine(tabletStore)
        phoneDatabase.searchHistoryDAO().insertAll(
            listOf(
                searchEntry("spices", 1_000),
                searchEntry("recipes", 2_000),
                searchEntry("spices", 3_000)
            )
        )

        synchronize(
            HistorySyncCategory.SEARCH,
            phone,
            phoneStore,
            tablet,
            tabletStore
        )

        assertEquals(
            listOf("spices", "recipes", "spices"),
            tabletDatabase.searchHistoryDAO().getAllDirect()
                .mapNotNull(SearchHistoryEntry::search)
        )

        tabletStore.recordSearchDelete("spices")
        tabletDatabase.searchHistoryDAO().deleteAllWhereQuery("spices")
        synchronize(
            HistorySyncCategory.SEARCH,
            tablet,
            tabletStore,
            phone,
            phoneStore
        )

        assertEquals(
            listOf("recipes"),
            phoneDatabase.searchHistoryDAO().getAllDirect()
                .mapNotNull(SearchHistoryEntry::search)
        )
        assertEquals(
            listOf("recipes"),
            tabletDatabase.searchHistoryDAO().getAllDirect()
                .mapNotNull(SearchHistoryEntry::search)
        )

        val revived = searchEntry("spices", 4_000)
        phoneStore.recordSearch(
            revived.serviceId,
            requireNotNull(revived.search),
            requireNotNull(revived.creationDate).toInstant().toEpochMilli()
        )
        phoneDatabase.searchHistoryDAO().insert(revived)
        synchronize(
            HistorySyncCategory.SEARCH,
            phone,
            phoneStore,
            tablet,
            tabletStore
        )

        assertEquals(
            listOf("recipes", "spices"),
            tabletDatabase.searchHistoryDAO().getAllDirect()
                .mapNotNull(SearchHistoryEntry::search)
        )

        phoneStore.recordSearchAllDelete()
        phoneDatabase.searchHistoryDAO().deleteAll()
        synchronize(
            HistorySyncCategory.SEARCH,
            phone,
            phoneStore,
            tablet,
            tabletStore
        )

        assertTrue(phoneDatabase.searchHistoryDAO().getAllDirect().isEmpty())
        assertTrue(tabletDatabase.searchHistoryDAO().getAllDirect().isEmpty())
    }

    @Test
    fun searchSyncAndTombstonesStayWithinTheirProfiles() {
        val first = "11111111-1111-4111-8111-111111111111"
        val second = "22222222-2222-4222-8222-222222222222"
        val phoneStore = RoomHistorySyncStore(phoneDatabase, newPeerId())
        val tabletStore = RoomHistorySyncStore(tabletDatabase, newPeerId())
        val phone = HistorySyncEngine(phoneStore)
        val tablet = HistorySyncEngine(tabletStore)
        phoneDatabase.searchHistoryDAO().insertAll(
            listOf(
                searchEntry("shared", 1000).copy(profileId = first),
                searchEntry("shared", 2000).copy(profileId = second),
                searchEntry("other", 3000).copy(profileId = first),
                searchEntry("legacy default", 4000)
            )
        )
        synchronize(HistorySyncCategory.SEARCH, phone, phoneStore, tablet, tabletStore)
        assertEquals(
            listOf("shared", "other"),
            tabletDatabase.searchHistoryDAO()
                .getAllDirectForProfile(first).map { it.search }
        )
        tabletStore.recordSearchDelete(first, "shared")
        tabletDatabase.searchHistoryDAO().deleteAllWhereQueryForProfile(first, "shared")
        synchronize(HistorySyncCategory.SEARCH, tablet, tabletStore, phone, phoneStore)
        assertEquals(
            listOf("other"),
            phoneDatabase.searchHistoryDAO()
                .getAllDirectForProfile(first).map { it.search }
        )
        assertEquals(
            listOf("shared"),
            phoneDatabase.searchHistoryDAO()
                .getAllDirectForProfile(second).map { it.search }
        )
        phoneStore.recordSearchAllDelete(first)
        phoneDatabase.searchHistoryDAO().deleteAllForProfile(first)
        synchronize(HistorySyncCategory.SEARCH, phone, phoneStore, tablet, tabletStore)
        assertTrue(tabletDatabase.searchHistoryDAO().getAllDirectForProfile(first).isEmpty())
        assertEquals(
            listOf("shared"),
            tabletDatabase.searchHistoryDAO()
                .getAllDirectForProfile(second).map { it.search }
        )
        assertEquals(
            listOf("legacy default"),
            tabletDatabase.searchHistoryDAO()
                .getAllDirectForProfile(SearchHistoryEntry.DEFAULT_PROFILE_ID).map { it.search }
        )
        phoneStore.recordSearch(first, 0, "shared", 5000)
        phoneDatabase.searchHistoryDAO().insert(searchEntry("shared", 5000).copy(profileId = first))
        synchronize(HistorySyncCategory.SEARCH, phone, phoneStore, tablet, tabletStore)
        assertEquals(
            listOf("shared"),
            tabletDatabase.searchHistoryDAO()
                .getAllDirectForProfile(first).map { it.search }
        )
    }

    @Test
    fun learningNoteEditsAndDeletionTombstonesConvergeThroughRoomStores() {
        val phoneStore = RoomHistorySyncStore(phoneDatabase, newPeerId())
        val tabletStore = RoomHistorySyncStore(tabletDatabase, newPeerId())
        val phone = HistorySyncEngine(phoneStore)
        val tablet = HistorySyncEngine(tabletStore)
        val phoneStreamId = phoneDatabase.streamDAO().upsert(testStream())
        val original = LearningNoteEntity(
            noteId = "99de68c3-22d6-4186-8056-c4e559006fc5",
            streamId = phoneStreamId,
            timestampMillis = 12_000,
            noteText = "Original note",
            createdAtEpochMillis = 1_000,
            updatedAtEpochMillis = 1_000
        )
        phoneDatabase.learningNoteDAO().upsert(original)
        phoneStore.recordLearningNoteUpsert(original.noteId)

        synchronize(
            HistorySyncCategory.LEARNING_NOTES,
            phone,
            phoneStore,
            tablet,
            tabletStore
        )

        val tabletCopy = requireNotNull(tabletDatabase.learningNoteDAO().getNote(original.noteId))
        assertEquals(original.timestampMillis, tabletCopy.timestampMillis)
        assertEquals(original.noteText, tabletCopy.noteText)

        val phoneEdit = requireNotNull(phoneDatabase.learningNoteDAO().getNote(original.noteId))
            .copy(noteText = "Phone edit", updatedAtEpochMillis = 2_000)
        phoneDatabase.learningNoteDAO().upsert(phoneEdit)
        phoneStore.recordLearningNoteUpsert(phoneEdit.noteId)
        val tabletEdit = tabletCopy.copy(noteText = "Tablet edit", updatedAtEpochMillis = 2_000)
        tabletDatabase.learningNoteDAO().upsert(tabletEdit)
        tabletStore.recordLearningNoteUpsert(tabletEdit.noteId)

        synchronize(
            HistorySyncCategory.LEARNING_NOTES,
            phone,
            phoneStore,
            tablet,
            tabletStore
        )
        synchronize(
            HistorySyncCategory.LEARNING_NOTES,
            tablet,
            tabletStore,
            phone,
            phoneStore
        )

        val convergedPhone = requireNotNull(
            phoneDatabase.learningNoteDAO().getNote(original.noteId)
        )
        val convergedTablet = requireNotNull(
            tabletDatabase.learningNoteDAO().getNote(original.noteId)
        )
        assertEquals(convergedPhone.noteText, convergedTablet.noteText)

        tabletStore.recordLearningNoteDelete(convergedTablet)
        tabletDatabase.learningNoteDAO().delete(convergedTablet.noteId)
        synchronize(
            HistorySyncCategory.LEARNING_NOTES,
            tablet,
            tabletStore,
            phone,
            phoneStore
        )

        assertTrue(phoneDatabase.learningNoteDAO().getAllDirect().isEmpty())
        assertTrue(tabletDatabase.learningNoteDAO().getAllDirect().isEmpty())
    }

    @Test
    fun guardedCompletionUndoRestoresPriorProgressOnBothPeersWithoutDeletingHistory() {
        val phoneStore = RoomHistorySyncStore(phoneDatabase, newPeerId())
        val tabletStore = RoomHistorySyncStore(tabletDatabase, newPeerId())
        val phone = HistorySyncEngine(phoneStore)
        val tablet = HistorySyncEngine(tabletStore)
        val profile = ProfileManager.DEFAULT_PROFILE_ID
        val streamId = phoneDatabase.streamDAO().upsert(testStream())
        val history = StreamHistoryEntity(streamId, dateTime(1000), 2, profile)
        phoneDatabase.streamHistoryDAO().insert(history)
        phoneDatabase.streamStateDAO().upsert(StreamStateEntity(streamId, 24_000, profile))

        val token = checkNotNull(phoneStore.markWatchedProgressWithUndo(profile, streamId, 2000))
        synchronize(HistorySyncCategory.WATCH, phone, phoneStore, tablet, tabletStore)
        assertEquals(180_000L, tabletDatabase.streamStateDAO().getAllDirect().single().progressMillis)

        assertTrue(phoneStore.undoWatchedProgress(token, 3000))
        assertFalse(phoneStore.undoWatchedProgress(token, 4000))
        synchronize(HistorySyncCategory.WATCH, phone, phoneStore, tablet, tabletStore)
        assertEquals(history, phoneDatabase.streamHistoryDAO().getAllDirect().single())
        val peerHistory = tabletDatabase.streamHistoryDAO().getAllDirect().single()
        assertEquals(history.repeatCount, peerHistory.repeatCount)
        assertEquals(history.accessDate, peerHistory.accessDate)
        assertEquals(24_000L, phoneDatabase.streamStateDAO().getAllDirect().single().progressMillis)
        assertEquals(24_000L, tabletDatabase.streamStateDAO().getAllDirect().single().progressMillis)
    }

    @Test
    fun missingPriorProgressIsRestoredWithoutRemovingExistingWatchEvent() {
        val phoneStore = RoomHistorySyncStore(phoneDatabase, newPeerId())
        val tabletStore = RoomHistorySyncStore(tabletDatabase, newPeerId())
        val phone = HistorySyncEngine(phoneStore)
        val tablet = HistorySyncEngine(tabletStore)
        val profile = ProfileManager.DEFAULT_PROFILE_ID
        val streamId = phoneDatabase.streamDAO().upsert(testStream())
        val history = StreamHistoryEntity(streamId, dateTime(1000), 1, profile)
        phoneDatabase.streamHistoryDAO().insert(history)

        val token = checkNotNull(phoneStore.markWatchedProgressWithUndo(profile, streamId, 2000))
        synchronize(HistorySyncCategory.WATCH, phone, phoneStore, tablet, tabletStore)
        assertTrue(phoneStore.undoWatchedProgress(token, 3000))
        synchronize(HistorySyncCategory.WATCH, phone, phoneStore, tablet, tabletStore)
        assertTrue(phoneDatabase.streamStateDAO().getAllDirect().isEmpty())
        assertTrue(tabletDatabase.streamStateDAO().getAllDirect().isEmpty())
        assertEquals(history, phoneDatabase.streamHistoryDAO().getAllDirect().single())
        assertEquals(1L, tabletDatabase.streamHistoryDAO().getAllDirect().single().repeatCount)
    }

    @Test
    fun firstCompletionAndUndoSynchronizeWithoutInventingAWatchHistoryVisit() {
        val phoneStore = RoomHistorySyncStore(phoneDatabase, newPeerId())
        val tabletStore = RoomHistorySyncStore(tabletDatabase, newPeerId())
        val phone = HistorySyncEngine(phoneStore)
        val tablet = HistorySyncEngine(tabletStore)
        val profile = ProfileManager.DEFAULT_PROFILE_ID
        val streamId = phoneDatabase.streamDAO().upsert(testStream())

        val token = checkNotNull(phoneStore.markWatchedProgressWithUndo(profile, streamId, 2000))
        synchronize(HistorySyncCategory.WATCH, phone, phoneStore, tablet, tabletStore)
        assertTrue(phoneDatabase.streamHistoryDAO().getAllDirect().isEmpty())
        assertTrue(tabletDatabase.streamHistoryDAO().getAllDirect().isEmpty())
        assertEquals(180_000L, tabletDatabase.streamStateDAO().getAllDirect().single().progressMillis)
        assertTrue(phoneStore.undoWatchedProgress(token, 3000))
        synchronize(HistorySyncCategory.WATCH, phone, phoneStore, tablet, tabletStore)
        assertTrue(phoneDatabase.streamStateDAO().getAllDirect().isEmpty())
        assertTrue(tabletDatabase.streamStateDAO().getAllDirect().isEmpty())
        assertTrue(tabletDatabase.streamHistoryDAO().getAllDirect().isEmpty())
    }

    @Test
    fun firstCompletionUndoDoesNotDeleteAnIndependentWatchEvent() {
        val phoneStore = RoomHistorySyncStore(phoneDatabase, newPeerId())
        val tabletStore = RoomHistorySyncStore(tabletDatabase, newPeerId())
        val phone = HistorySyncEngine(phoneStore)
        val tablet = HistorySyncEngine(tabletStore)
        val profile = ProfileManager.DEFAULT_PROFILE_ID
        val streamId = phoneDatabase.streamDAO().upsert(testStream())
        val tabletStreamId = tabletDatabase.streamDAO().upsert(testStream())
        val token = checkNotNull(phoneStore.markWatchedProgressWithUndo(profile, streamId, 2000))
        tabletStore.recordWatchEvent(profile, tabletStreamId, 2500, 1)
        tabletDatabase.streamHistoryDAO().insert(StreamHistoryEntity(tabletStreamId, dateTime(2500), 1, profile))

        // Even a watch event not known to the undoing device must survive synchronization.
        assertTrue(phoneStore.undoWatchedProgress(token, 3000))
        synchronize(HistorySyncCategory.WATCH, phone, phoneStore, tablet, tabletStore)
        assertEquals(1L, phoneDatabase.streamHistoryDAO().getAllDirect().single().repeatCount)
        assertEquals(1L, tabletDatabase.streamHistoryDAO().getAllDirect().single().repeatCount)
        assertTrue(phoneDatabase.streamStateDAO().getAllDirect().isEmpty())
        assertTrue(tabletDatabase.streamStateDAO().getAllDirect().isEmpty())
    }

    @Test
    fun completionUndoRefusesLaterPlaybackEvenIfThePositionReturnsToTheSameValue() {
        val store = RoomHistorySyncStore(phoneDatabase, newPeerId())
        val profile = ProfileManager.DEFAULT_PROFILE_ID
        val streamId = phoneDatabase.streamDAO().upsert(testStream())
        phoneDatabase.streamHistoryDAO().insert(StreamHistoryEntity(streamId, dateTime(1000), 1, profile))
        phoneDatabase.streamStateDAO().upsert(StreamStateEntity(streamId, 20_000, profile))
        val token = checkNotNull(store.markWatchedProgressWithUndo(profile, streamId, 2000))
        store.recordProgress(profile, streamId, 10_000, 3000)
        phoneDatabase.streamStateDAO().upsert(StreamStateEntity(streamId, 10_000, profile))
        store.recordProgress(profile, streamId, 180_000, 4000)
        phoneDatabase.streamStateDAO().upsert(StreamStateEntity(streamId, 180_000, profile))

        assertFalse(store.undoWatchedProgress(token, 5000))
        assertEquals(180_000L, phoneDatabase.streamStateDAO().getAllDirect().single().progressMillis)
    }

    private fun synchronize(
        category: HistorySyncCategory,
        initiator: HistorySyncEngine,
        initiatorStore: HistorySyncStore,
        responder: HistorySyncEngine,
        responderStore: HistorySyncStore
    ) {
        while (true) {
            val request = initiator.createRequest(
                responderStore.localPeerId,
                category
            )
            val response = responder.handleRequest(
                initiatorStore.localPeerId,
                request
            )
            initiator.handleResponse(
                responderStore.localPeerId,
                category,
                response
            )
            if (!request.hasMore && !response.hasMore) {
                return
            }
        }
    }

    private fun newDatabase(): AppDatabase {
        return Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java
        ).allowMainThreadQueries()
            .build()
    }

    private fun newPeerId(): String {
        val privateKey = generateKeyPair(KeyType.ED25519).first
        return DeviceIdentity(privateKey).peerId.toBase58()
    }

    private fun searchEntry(query: String, epochMillis: Long) = SearchHistoryEntry(
        creationDate = dateTime(epochMillis),
        serviceId = SERVICE_ID,
        search = query
    )

    private fun dateTime(epochMillis: Long): OffsetDateTime {
        return OffsetDateTime.ofInstant(
            Instant.ofEpochMilli(epochMillis),
            ZoneOffset.UTC
        )
    }

    private fun testStream() = StreamEntity(
        serviceId = SERVICE_ID,
        url = STREAM_URL,
        title = "History test",
        streamType = StreamType.VIDEO_STREAM,
        duration = 180,
        uploader = "Uploader"
    )

    private fun localMediaStream() = StreamEntity(
        serviceId = LOCAL_SERVICE_ID,
        url = LOCAL_STREAM_URL,
        title = "Local history test",
        streamType = StreamType.VIDEO_STREAM,
        duration = 60,
        uploader = "On this device",
        sourceType = StreamEntity.SOURCE_TYPE_LOCAL
    )

    companion object {
        private const val SERVICE_ID = 0
        private const val STREAM_URL = "https://example.com/watch/history"
        private const val LOCAL_SERVICE_ID = -1
        private const val LOCAL_STREAM_URL = "content://media/external/video/media/42"
    }
}
