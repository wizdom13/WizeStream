/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import android.app.Application
import androidx.room.Room
import io.libp2p.core.crypto.KeyType
import io.libp2p.core.crypto.generateKeyPair
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.sync.HistorySyncRecordEntity
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.sync.DeviceIdentity
import org.schabi.newpipe.sync.HistoryRecordCodec
import org.schabi.newpipe.sync.HistoryRecordId
import org.schabi.newpipe.sync.HistoryRecordType
import org.schabi.newpipe.sync.HistorySyncCategory
import org.schabi.newpipe.sync.MAX_HISTORY_CHANGES_PER_BATCH
import org.schabi.newpipe.sync.RoomHistorySyncStore
import org.schabi.newpipe.sync.SyncedHistoryRecord
import org.schabi.newpipe.sync.SyncedHistoryStream
import org.schabi.newpipe.sync.SyncedWatchEvent

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HistoryArchivePreviewTest {
    private lateinit var database: AppDatabase

    @Before
    fun setup() {
        database = newDatabase()
    }

    @After
    fun cleanup() = database.close()

    @Test
    fun previewExplainsConflictsAndBothPoliciesKeepExistingMetadataAndCounts() {
        val original = watch("original", 10, 2).copy(contentCategory = "COURSES")
        val duplicate = watch("duplicate", 10, 0).copy(contentCategory = "COURSES")
        val added = watch("new", 30, 0).copy(contentCategory = "COURSES")
        val first = HistoryArchiveStore(database, "first")
        val second = HistoryArchiveStore(database, "second")
        val existing = HistoryArchive(watches = listOf(original, duplicate))
        first.merge(existing)
        second.merge(existing)
        val untouched = second.export()
        val incoming = HistoryArchive(
            watches = listOf(
                duplicate,
                original.copy(repeatCount = 9),
                original.copy(timestamp = 20, title = "Different title"),
                added,
                watch("unknown", 40),
                watch("track", 50).copy(contentCategory = "TRACKS")
            )
        )
        val filter = HistoryTransferFilter(categories = setOf("COURSES"), includeUnknownCategory = false)
        val preview = first.preview(incoming, filter)
        assertEquals(1, preview.newCount)
        assertEquals(1, preview.duplicateCount)
        assertEquals(2, preview.conflictingCount)
        assertEquals(2, preview.excludedCount)
        assertEquals(1, preview.unknownCategoryCount)
        assertEquals(2, preview.addableCount)
        assertEquals(1, preview.withoutConflictsCount)
        assertEquals(existing.watches.toSet(), first.export().watches.toSet())
        assertEquals(2, first.applyPreview(incoming, filter, preview, omitConflicts = false))
        assertEquals(2L, first.export().watches.single { it.url == original.url && it.timestamp == 10L }.repeatCount)
        assertEquals(original.title, first.export().watches.single { it.url == original.url && it.timestamp == 20L }.title)
        assertEquals(0L, first.export().watches.single { it.url == added.url }.repeatCount)
        assertEquals(untouched, second.export())

        val skipPreview = second.preview(incoming, filter)
        assertEquals(1, second.applyPreview(incoming, filter, skipPreview, omitConflicts = true))
        assertEquals((existing.watches + added).toSet(), second.export().watches.toSet())
    }

    @Test
    fun equalCountsDoNotMakeAChangedPreviewSafeAndConfirmationIsAtomic() {
        val store = HistoryArchiveStore(database, "target")
        val initial = watch("existing", 1)
        store.merge(HistoryArchive(watches = listOf(initial)))
        val incoming = HistoryArchive(watches = listOf(watch("new", 2)))
        val filter = HistoryTransferFilter()
        val preview = store.preview(incoming, filter)
        val stream = database.streamDAO().getStreamDirect(0, initial.url)!!
        database.streamDAO().update(stream.copy(title = "Changed after preview"))
        val refreshed = store.preview(incoming, filter)
        assertEquals(preview.newCount, refreshed.newCount)
        assertFalse(preview.fingerprint == refreshed.fingerprint)
        assertThrows(HistoryPreviewChangedException::class.java) {
            store.applyPreview(incoming, filter, preview, omitConflicts = false)
        }
        assertEquals(listOf(initial.url), store.export().watches.map { it.url })
        assertEquals(1, store.applyPreview(incoming, filter, refreshed, omitConflicts = false))
    }

    @Test
    fun duplicateAndConflictingRowsInsideOneFileCannotInflateHistory() {
        val event = watch("same", 1, 0)
        val archive = HistoryArchive(watches = listOf(event, event, event.copy(repeatCount = 4)))
        val store = HistoryArchiveStore(database, "target")
        val preview = store.preview(archive)
        assertEquals(3, preview.conflictingCount)
        assertEquals(1, preview.addableCount)
        assertEquals(0, preview.withoutConflictsCount)
        assertEquals(0, store.applyPreview(archive, HistoryTransferFilter(), preview, omitConflicts = true))
        assertEquals(1, store.merge(archive))
        assertEquals(listOf(event), store.export().watches)
        assertEquals(0, store.merge(archive))
    }

    @Test
    fun targetProfileRemovalAndCancellationAfterJournalWritesLeaveNoPartialImport() {
        val profile = ProfileManager.DEFAULT_PROFILE_ID
        val journal = RoomHistorySyncStore(database, peer())
        var available = true
        var cancelDuringWrite = false
        val store = HistoryArchiveStore(
            database,
            profile,
            recordWatch = { id, time, count ->
                journal.recordWatchEvent(profile, id, time, count)
                if (cancelDuringWrite) available = false
            },
            checkAvailable = { check(available) { "Profile removed or operation cancelled" } }
        )
        val archive = HistoryArchive(watches = listOf(watch("new", 10)))
        val preview = store.preview(archive)
        available = false
        assertThrows(IllegalStateException::class.java) { store.applyPreview(archive, HistoryTransferFilter(), preview, false) }
        assertTrue(database.streamHistoryDAO().getAllDirectForProfile(profile).isEmpty())
        available = true
        cancelDuringWrite = true
        assertThrows(IllegalStateException::class.java) { store.applyPreview(archive, HistoryTransferFilter(), preview, false) }
        assertTrue(database.streamHistoryDAO().getAllDirectForProfile(profile).isEmpty())
        assertTrue(database.historySyncDAO().getRecords(HistorySyncCategory.WATCH.name).isEmpty())
        assertTrue(database.historySyncDAO().getOriginStates(HistorySyncCategory.WATCH.name).isEmpty())
        assertEquals(null, database.streamDAO().getStreamDirect(0, archive.watches.single().url))
    }

    @Test
    fun syncCompactionDoesNotMakePreviouslyImportedWatchDatesNewAgain() {
        val profile = ProfileManager.DEFAULT_PROFILE_ID
        val journal = RoomHistorySyncStore(database, peer())
        val store = HistoryArchiveStore(database, profile, recordWatch = { id, time, count -> journal.recordWatchEvent(profile, id, time, count) })
        val archive = HistoryArchive(watches = listOf(watch("shared", 10, 0), watch("shared", 20, 2)))
        assertEquals(2, store.merge(archive))
        val remoteDatabase = newDatabase()
        try {
            val remote = RoomHistorySyncStore(remoteDatabase, peer())
            remote.applyChanges(HistorySyncCategory.WATCH, journal.getPendingChanges(HistorySyncCategory.WATCH, remote.localPeerId, MAX_HISTORY_CHANGES_PER_BATCH).changes)
            val remoteId = remoteDatabase.streamDAO().getStreamDirect(0, archive.watches.first().url)!!.uid
            remote.recordWatchEvent(profile, remoteId, 30, 1)
            journal.applyChanges(HistorySyncCategory.WATCH, remote.getPendingChanges(HistorySyncCategory.WATCH, journal.localPeerId, MAX_HISTORY_CHANGES_PER_BATCH).changes)
            val compacted = store.export()
            assertEquals(1, compacted.watches.size)
            assertEquals(30L, compacted.watches.single().timestamp)
            assertEquals(3L, compacted.watches.single().repeatCount)
            assertTrue(store.export(HistoryTransferFilter(fromEpochMillis = 10, untilEpochMillis = 30)).watches.isEmpty())
            val journalSize = database.historySyncDAO().getRecords(HistorySyncCategory.WATCH.name).size
            val preview = store.preview(archive)
            assertEquals(2, preview.duplicateCount)
            assertEquals(0, store.applyPreview(archive, HistoryTransferFilter(), preview, omitConflicts = false))
            assertEquals(compacted, store.export())
            assertEquals(journalSize, database.historySyncDAO().getRecords(HistorySyncCategory.WATCH.name).size)

            // An intentional unwatch is different: old, suppressed events must not block a restore.
            val streamId = database.streamDAO().getStreamDirect(0, archive.watches.first().url)!!.uid
            journal.recordWatchStreamDelete(profile, streamId)
            database.streamHistoryDAO().deleteStreamHistoryForProfile(profile, streamId)
            assertEquals(2, store.preview(archive).newCount)
            assertEquals(2, store.merge(archive))
        } finally {
            remoteDatabase.close()
        }
    }

    @Test
    fun searchReimportRemainsIdempotentAfterSyncNormalizesWhitespace() {
        val profile = ProfileManager.DEFAULT_PROFILE_ID
        val journal = RoomHistorySyncStore(database, peer())
        val source = HistoryArchiveStore(database, profile, recordSearch = { service, query, time -> journal.recordSearch(profile, service, query, time) })
        val archive = HistoryArchive(searches = listOf(ArchivedSearch(0, "  original query  ", 10)))
        assertEquals(1, source.merge(archive))
        val remoteDatabase = newDatabase()
        try {
            val remote = RoomHistorySyncStore(remoteDatabase, peer())
            remote.applyChanges(HistorySyncCategory.SEARCH, journal.getPendingChanges(HistorySyncCategory.SEARCH, remote.localPeerId, MAX_HISTORY_CHANGES_PER_BATCH).changes)
            val target = HistoryArchiveStore(remoteDatabase, profile)
            assertEquals("original query", target.export().searches.single().query)
            assertEquals(1, target.preview(archive).duplicateCount)
            assertEquals(0, target.merge(archive))
            assertEquals(1, target.export().searches.size)
        } finally {
            remoteDatabase.close()
        }
    }

    @Test
    fun journalPagingFindsOlderUnindexedEventsAndAppliesGlobalDeletionCutoffs() {
        val profile = ProfileManager.DEFAULT_PROFILE_ID
        val stream = SyncedHistoryStream(0, "https://example.com/shared", "Title", "VIDEO_STREAM", 120, "Uploader")
        for (index in 1..300) {
            database.historySyncDAO().upsertRecord(
                HistorySyncRecordEntity(
                    category = HistorySyncCategory.WATCH.name,
                    recordId = UUID(0, index.toLong()).toString(),
                    profileId = profile,
                    recordType = HistoryRecordType.WATCH_EVENT.name,
                    lamportVersion = index.toLong(),
                    originPeerId = "peer",
                    originRevision = index.toLong(),
                    isDeleted = false,
                    recordJson = HistoryRecordCodec.encode(SyncedHistoryRecord(watchEvent = SyncedWatchEvent(stream, index.toLong(), 1)))
                )
            )
        }
        val requested = listOf(watch("shared", 1), watch("shared", 300))
        val matches = HistoryArchiveJournal.activeWatchCounts(database, profile, requested) {}
        assertEquals(2, matches.counts.size)
        assertTrue(matches.counts.values.all { it == setOf(1L) })
        assertTrue(HistoryArchiveJournal.activeWatchCounts(database, "another-profile", requested) {}.counts.isEmpty())
        database.historySyncDAO().upsertRecord(
            HistorySyncRecordEntity(
                category = HistorySyncCategory.WATCH.name,
                recordId = HistoryRecordId.watchAllTombstone(profile),
                profileId = profile,
                recordType = HistoryRecordType.WATCH_ALL_TOMBSTONE.name,
                lamportVersion = 301,
                originPeerId = "peer",
                originRevision = 301,
                isDeleted = false,
                recordJson = null
            )
        )
        assertTrue(HistoryArchiveJournal.activeWatchCounts(database, profile, requested) {}.counts.isEmpty())
    }

    @Test
    fun invalidLaterEntryCannotPartiallyImportEarlierRows() {
        val store = HistoryArchiveStore(database, "target")
        val archive = HistoryArchive(watches = listOf(watch("valid", 1), watch("invalid", 2, -1)))
        assertThrows(IllegalArgumentException::class.java) { store.merge(archive) }
        assertTrue(store.export().watches.isEmpty())
        assertEquals(null, database.streamDAO().getStreamDirect(0, archive.watches.first().url))
    }

    private fun newDatabase(): AppDatabase = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java).allowMainThreadQueries().build()
    private fun peer() = DeviceIdentity(generateKeyPair(KeyType.ED25519).first).peerId.toBase58()
    private fun watch(id: String, time: Long, count: Long = 1) = ArchivedWatch(0, "https://example.com/$id", "Title", "VIDEO_STREAM", 120, "Uploader", time, count)
}
