package org.schabi.newpipe.settings.export

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.StringWriter
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.database.subscription.NotificationMode
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.profiles.ProfileManager

class LibreTubeImporterTest {
    private val profile = ProfileManager.DEFAULT_PROFILE_ID
    private val first = LibreTubeVideo("abcdefghijk", "First")
    private val second = LibreTubeVideo("lmnopqrstuv", "Second")
    private val channel = LibreTubeChannel("UCabcdefghijklmnopqrstuv", "Channel")

    @Test
    fun notificationsRoundTripOnlyForNewExplicitSubscriptions() {
        withDatabase { db ->
            val muted = LibreTubeChannel("UCabcdefghijklmnopqrstuw", "Muted")
            val data = backup().copy(subscriptions = listOf(channel, muted), ignoredChannels = setOf(muted.id))
            val categories = setOf(LibreTubeCategory.SUBSCRIPTIONS)
            LibreTubeImporter(db, profile).import(data, categories, 1700000000000)
            val output = StringWriter()
            LibreTubeExporter(db, profile) {}.write(output, includeNotifications = true)
            val parsed = LibreTubeBackupParser.parse(output.toString())
            assertEquals(setOf(muted.id), parsed.ignoredChannels)
            LibreTubeImporter(db, profile).import(parsed.copy(ignoredChannels = emptySet()), categories, 1700000000001)
            assertEquals(0, db.subscriptionDAO().getSubscriptionDirectForProfile(profile, 0, muted.url)?.notificationMode)
            assertEquals(1, db.subscriptionDAO().getSubscriptionDirectForProfile(profile, 0, channel.url)?.notificationMode)
        }
    }

    @Test
    fun reimportCanRepairOnlyExplicitChannelFlagsInTheChosenProfile() {
        withDatabase { db ->
            val dao = db.subscriptionDAO()
            val local = SubscriptionEntity(serviceId = 0, url = channel.url, name = "Local", profileId = profile, notificationKeywords = "news")
            val id = dao.insert(local)
            val other = dao.insert(local.copy(profileId = "other"))
            val updates = mutableListOf<Long>()
            val baselines = mutableListOf<Long>()
            val importer = LibreTubeImporter(
                db,
                profile,
                recordSubscription = { updates.add(it.uid) },
                onEnabled = { ids, time ->
                    assertEquals(1700000000000L, time)
                    baselines.addAll(ids)
                }
            )

            fun restore(data: LibreTubeBackup) = importer.import(data, setOf(LibreTubeCategory.SUBSCRIPTIONS), 1700000000000, updateExistingNotifications = true).updatedNotifications

            val enabled = backup().copy(ignoredChannels = emptySet())
            assertEquals(0, restore(backup()))
            assertEquals(0, restore(enabled.copy(subscriptions = emptyList())))
            assertEquals(1, restore(enabled))
            assertEquals(local.copy(uid = id, notificationMode = NotificationMode.ENABLED), dao.getSubscription(id))
            assertEquals(NotificationMode.DISABLED, dao.getSubscription(other).notificationMode)
            assertEquals(0, restore(enabled))
            assertEquals(1, restore(enabled.copy(ignoredChannels = setOf(channel.id))))
            assertEquals(listOf(id, id), updates)
            assertEquals(listOf(id), baselines)
            dao.setNotificationSettingsForProfile(profile, id, NotificationMode.KEYWORDS_ONLY, "news")
            assertEquals(0, restore(enabled))
            assertEquals(NotificationMode.KEYWORDS_ONLY, dao.getSubscription(id).notificationMode)
        }
    }

    private fun backup() = LibreTubeBackup(
        listOf(channel),
        listOf(LibreTubeGroup("Science", listOf(channel.id), 0)),
        listOf(first),
        mapOf(first.id to 12000L),
        listOf(LibreTubePlaylist("Videos", listOf(second, first, second))),
        listOf(LibreTubeBookmark("PLabcdefghijk", "Bookmark", 4)),
        0
    )
    private fun database() = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()

    private fun withDatabase(block: (AppDatabase) -> Unit) {
        val db = database()
        try {
            block(db)
        } finally {
            db.close()
        }
    }

    @Test
    fun exportKeepsMembershipAndPlaylistOrderWithoutExportingSettingsOrHistory() {
        withDatabase { db ->
            LibreTubeImporter(db, profile).import(backup(), LibreTubeCategory.entries.toSet(), 1700000000000)
            val output = StringWriter()
            LibreTubeExporter(db, profile) {}.write(output)
            val json = JSONObject(output.toString())
            assertTrue(json.has("preferences") && json.isNull("preferences"))
            assertTrue(!json.has("watchHistory") && !json.has("watchPositions"))
            val restored = LibreTubeBackupParser.parse(output.toString())
            assertEquals(channel.id, restored.subscriptions.single().id)
            assertEquals(listOf(channel.id), restored.groups.single().channels)
            assertEquals(listOf(second.id, first.id, second.id), restored.playlists.single().videos.map { it.id })
            assertEquals("PLabcdefghijk", restored.bookmarks.single().id)
            val other = StringWriter()
            LibreTubeExporter(db, "another-profile") {}.write(other)
            val empty = LibreTubeBackupParser.parse(other.toString())
            assertTrue(empty.subscriptions.isEmpty() && empty.groups.isEmpty() && empty.playlists.isEmpty() && empty.bookmarks.isEmpty())
        }
    }

    @Test
    fun historyAndMillisecondPositionsRequireSeparateOptIns() {
        withDatabase { db ->
            LibreTubeImporter(db, profile).import(backup(), LibreTubeCategory.entries.toSet(), 1700000000000)
            fun export(target: String, history: Boolean, positions: Boolean): LibreTubeBackup {
                val output = StringWriter()
                LibreTubeExporter(db, target) {}.write(output, history, positions)
                return LibreTubeBackupParser.parse(output.toString())
            }
            val watched = export(profile, true, false)
            assertEquals(first.id, watched.history.single().id)
            assertTrue(watched.positions.isEmpty())
            val progress = export(profile, false, true)
            assertTrue(progress.history.isEmpty())
            assertEquals(mapOf(first.id to 12000L), progress.positions)
            val other = export("another-profile", true, true)
            assertTrue(other.history.isEmpty() && other.positions.isEmpty())
        }
    }

    @Test fun allCategoriesAreIdempotentAndKeepExistingDataAndPlaylistOccurrences() {
        withDatabase { db ->
            db.subscriptionDAO().insert(SubscriptionEntity(serviceId = 0, url = channel.url, name = "My custom name", notificationMode = 1, profileId = profile))
            val importer = LibreTubeImporter(db, profile)
            importer.import(backup(), LibreTubeCategory.entries.toSet(), 1700000000000)
            val streamId = db.streamDAO().getStreamDirect(0, first.url)!!.uid
            db.streamStateDAO().upsert(StreamStateEntity(streamId, 5000, profile))
            assertEquals(0, importer.import(backup(), LibreTubeCategory.entries.toSet(), 1800000000000).added)
            val subscription = db.subscriptionDAO().getSubscriptionDirectForProfile(profile, 0, channel.url)!!
            assertEquals("My custom name", subscription.name)
            assertEquals(1, subscription.notificationMode)
            val group = db.feedGroupDAO().getAllDirectForProfile(profile).single()
            assertEquals(listOf(subscription.uid), db.feedGroupDAO().getSubscriptionIdsFor(group.uid).blockingFirst())
            assertEquals(5000L, db.streamStateDAO().getAllDirectForProfile(profile).single().progressMillis)
            assertEquals(1700000000000L, db.streamHistoryDAO().getAllDirectForProfile(profile).single().accessDate.toInstant().toEpochMilli())
            val playlist = db.playlistDAO().getAllDirectForProfile(profile).single()
            assertEquals(listOf(second.url, first.url, second.url), db.playlistStreamDAO().getOrderedStreamsDirectForProfile(profile, playlist.uid).map { it.url })
            assertEquals(1, db.playlistRemoteDAO().getAllDirectForProfile(profile).size)
        }
    }

    @Test fun selectionsAndProfilesAreIsolatedAndFailuresRollBack() {
        withDatabase { db ->
            LibreTubeImporter(db, profile).import(backup(), setOf(LibreTubeCategory.SUBSCRIPTIONS), 1700000000000)
            assertTrue(db.playlistDAO().getAllDirectForProfile(profile).isEmpty())
            assertTrue(db.streamHistoryDAO().getAllDirectForProfile(profile).isEmpty())
            val other = "11111111-1111-1111-1111-111111111111"
            val failing = LibreTubeImporter(db, other, recordWatch = { _, _ -> error("Disk failure") })
            assertThrows(IllegalStateException::class.java) { failing.import(backup(), LibreTubeCategory.entries.toSet(), 1700000000000) }
            assertTrue(db.subscriptionDAO().getSubscriptionDirectForProfile(other, 0, channel.url) == null)
            assertTrue(db.feedGroupDAO().getAllDirectForProfile(other).isEmpty())
            assertEquals(1, db.feedGroupDAO().getAllDirectForProfile(profile).size)
            LibreTubeImporter(db, other).import(backup(), LibreTubeCategory.entries.toSet(), 1700000000000)
            assertEquals(1, db.playlistDAO().getAllDirectForProfile(other).size)
            assertTrue(db.playlistDAO().getAllDirectForProfile(profile).isEmpty())
        }
    }

    @Test fun emptyAndSameNamedPlaylistsRemainDistinctWithoutTouchingChangedLists() {
        withDatabase { db ->
            val data = backup().copy(playlists = listOf(LibreTubePlaylist("Same", emptyList()), LibreTubePlaylist("Same", listOf(first)), LibreTubePlaylist("Same", listOf(first))))
            val importer = LibreTubeImporter(db, profile)
            importer.import(data, setOf(LibreTubeCategory.PLAYLISTS), 1)
            assertEquals(3, db.playlistDAO().getAllDirectForProfile(profile).size)
            assertEquals(0, importer.import(data, setOf(LibreTubeCategory.PLAYLISTS), 2).added)
            importer.import(data.copy(playlists = listOf(LibreTubePlaylist("Same", listOf(second)))), setOf(LibreTubeCategory.PLAYLISTS), 3)
            assertEquals(4, db.playlistDAO().getAllDirectForProfile(profile).size)
        }
    }
}
