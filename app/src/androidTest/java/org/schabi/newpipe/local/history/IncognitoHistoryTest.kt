package org.schabi.newpipe.local.history

import android.content.Context
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.radio.RadioSongHistoryStore
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.testUtil.TestDatabase

class IncognitoHistoryTest {
    @Test
    fun incognitoSuppressesHistoryProgressAndSyncAcrossServicesAndProfiles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val searchKey = context.getString(R.string.enable_search_history_key)
        val watchKey = context.getString(R.string.enable_watch_history_key)
        val previous = listOf(searchKey, watchKey, IncognitoMode.KEY).associateWith { prefs.all[it] as? Boolean }
        val database = TestDatabase.createReplacingNewPipeDatabase()
        try {
            prefs.edit().putBoolean(searchKey, true).putBoolean(watchKey, true).commit()
            IncognitoMode.setEnabled(context, false)
            val manager = HistoryRecordManager(context)
            val info = StreamInfo(0, "fixture", "https://example.test/video", "Private video").apply {
                streamType = StreamType.VIDEO_STREAM
                duration = 120
                uploaderName = "Channel"
            }
            // An operation created before the toggle must also check at subscription time.
            val pending = manager.onSearched(0, "pending")
            IncognitoMode.setEnabled(context, true)
            pending.blockingGet()
            val privateRead = manager.loadStreamState(info)
            val station = PlayQueueItem.radioStation("Station", "https://example.test/radio", "Radio", false, null)
            val radio = RadioSongHistoryStore(context)
            val profileId = ProfileManager.getActiveProfileId(context)
            val privateSong = radio.record(station, "Private song", profileId)
            IncognitoMode.setEnabled(context, false)
            privateSong.blockingAwait()
            assertNull(privateRead.blockingGet())
            val delayedSearch = manager.onSearched(0, "old search")
            val delayedView = manager.onViewed(info)
            val delayedProgress = manager.saveStreamState(info, 15_000)
            val delayedSong = radio.record(station, "Old song", profileId)
            IncognitoMode.setEnabled(context, true)
            IncognitoMode.setEnabled(context, false)
            delayedSearch.blockingGet()
            delayedView.blockingGet()
            delayedProgress.blockingAwait()
            delayedSong.blockingAwait()
            // A missing resume lookup must not fetch or insert stream metadata.
            assertNull(manager.loadStreamState(info).blockingGet())
            assertNull(manager.loadStreamState(PlayQueueItem(info)).blockingGet())
            IncognitoMode.setEnabled(context, true)
            for (records in listOf(manager, HistoryRecordManager(context, "other-profile"))) {
                records.onSearched(0, "private search").blockingGet()
                records.onSearched(1, "other service").blockingGet()
                records.onViewed(info).blockingGet()
                records.saveStreamState(info, 30_000).blockingAwait()
            }
            for (table in listOf("streams", "search_history", "stream_history", "stream_state", "history_sync_changes", "history_sync_records")) {
                database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use {
                    it.moveToFirst()
                    assertEquals(table, 0, it.getInt(0))
                }
            }
            IncognitoMode.setEnabled(context, false)
            manager.onSearched(0, "public search").blockingGet()
            manager.onViewed(info).blockingGet()
            manager.saveStreamState(info, 30_000).blockingAwait()
            assertEquals(listOf("public search"), manager.getRelatedSearches("", 20, 20).blockingFirst())
            assertEquals(30_000L, manager.loadStreamState(info).blockingGet()!!.progressMillis)
        } finally {
            try {
                previous.forEach { (key, value) ->
                    if (value == null) prefs.edit().remove(key).commit() else prefs.edit().putBoolean(key, value).commit()
                }
            } finally {
                TestDatabase.closeReplacingNewPipeDatabase(database)
            }
        }
    }

    @Test
    fun localUnwatchedRequestsCannotCrossPrivateSessionBoundaries() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val watchKey = context.getString(R.string.enable_watch_history_key)
        val previous = listOf(watchKey, IncognitoMode.KEY).associateWith { prefs.all[it] as? Boolean }
        val database = TestDatabase.createReplacingNewPipeDatabase()
        try {
            prefs.edit().putBoolean(watchKey, true).commit()
            IncognitoMode.setEnabled(context, false)
            val manager = HistoryRecordManager(context)
            val item = PlayQueueItem.localMedia("Local video", "content://fixture/video", 120, null, null, null, "video/mp4", 1L, true, null)
            manager.onViewed(item).blockingGet()
            manager.saveStreamState(item, 30_000L).blockingAwait()
            assertEquals(30_000L, manager.loadStreamState(item).blockingGet()!!.progressMillis)
            val publicRequest = manager.markLocalMediaAsUnwatched(item)

            IncognitoMode.setEnabled(context, true)
            val privateRequest = manager.markLocalMediaAsUnwatched(item)
            IncognitoMode.setEnabled(context, false)
            publicRequest.blockingAwait()
            privateRequest.blockingAwait()

            assertEquals(30_000L, manager.loadStreamState(item).blockingGet()!!.progressMillis)
            assertEquals(1, manager.getStreamHistorySortedById().blockingFirst().size)

            manager.markLocalMediaAsUnwatched(item).blockingAwait()
            assertNull(manager.loadStreamState(item).blockingGet())
            assertEquals(0, manager.getStreamHistorySortedById().blockingFirst().size)
        } finally {
            try {
                previous.forEach { (key, value) ->
                    if (value == null) prefs.edit().remove(key).commit() else prefs.edit().putBoolean(key, value).commit()
                }
            } finally {
                TestDatabase.closeReplacingNewPipeDatabase(database)
            }
        }
    }
}
