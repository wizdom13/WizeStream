package org.schabi.newpipe.settings

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.preference.PreferenceManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.local.subscription.FeedGroupIcon
import org.schabi.newpipe.settings.export.BackupFileLocator
import org.schabi.newpipe.settings.export.DatabaseSnapshot
import org.schabi.newpipe.settings.export.ImportExportManager
import org.schabi.newpipe.streams.io.StoredFileHelper

@RunWith(AndroidJUnit4::class)
class PlaylistGroupBackupRoundTripTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun snapshotArchiveAndRestorePreserveBothMembershipTypesAcrossProfiles() {
        val firstProfile = FeedGroupEntity.DEFAULT_PROFILE_ID
        val secondProfile = "11111111-1111-1111-1111-111111111111"
        val restoredName = "playlist-group-backup-${UUID.randomUUID()}.db"
        val restoredFile = context.getDatabasePath(restoredName)
        // Exercise the actual replacement code without replacing the application's live database.
        val isolatedContext = object : ContextWrapper(context) {
            override fun getDatabasePath(name: String): File = restoredFile
        }
        val manager = ImportExportManager(BackupFileLocator(isolatedContext))
        val snapshot = File.createTempFile("playlist-group-snapshot-", ".db", context.cacheDir)
        val zip = File.createTempFile("playlist-group-backup-", ".zip", context.cacheDir)
        val backup = StoredFileHelper(context, null, Uri.fromFile(zip), "test")
        val source = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()

        try {
            val groups = source.feedGroupDAO()
            val playlists = source.playlistRemoteDAO()
            val firstGroup = groups.insert(
                FeedGroupEntity(0, "Podcasts", FeedGroupIcon.MUSIC, profileId = firstProfile)
            )
            val secondGroup = groups.insert(
                FeedGroupEntity(0, "Podcasts", FeedGroupIcon.MUSIC, profileId = secondProfile)
            )

            fun bookmark(profile: String, service: Int): Long = playlists.insert(
                PlaylistRemoteEntity(
                    serviceId = service,
                    orderingName = "Podcast",
                    url = "https://example.org/playlist",
                    thumbnailUrl = null,
                    uploader = null,
                    streamCount = 4,
                    profileId = profile
                )
            )

            fun channel(profile: String): Long = source.subscriptionDAO().insertIgnore(
                SubscriptionEntity(
                    serviceId = 0,
                    url = "https://example.org/channel",
                    name = "Channel",
                    profileId = profile
                )
            )

            val firstPlaylist = bookmark(firstProfile, 0)
            val otherServicePlaylist = bookmark(firstProfile, 1)
            val secondPlaylist = bookmark(secondProfile, 0)
            val firstChannel = channel(firstProfile)
            val secondChannel = channel(secondProfile)
            assertTrue(
                groups.updateRemotePlaylistsForGroupForProfile(
                    firstProfile,
                    firstGroup,
                    listOf(firstPlaylist, otherServicePlaylist)
                )
            )
            assertTrue(
                groups.updateRemotePlaylistsForGroupForProfile(
                    secondProfile,
                    secondGroup,
                    listOf(secondPlaylist)
                )
            )
            groups.updateSubscriptionsForGroupForProfile(firstProfile, firstGroup, listOf(firstChannel))
            groups.updateSubscriptionsForGroupForProfile(secondProfile, secondGroup, listOf(secondChannel))

            DatabaseSnapshot.create(source.openHelper.writableDatabase, snapshot)
            manager.exportDatabase(
                PreferenceManager.getDefaultSharedPreferences(context),
                backup,
                snapshot.toPath()
            )
            val staged = manager.stageDb(backup)
            try {
                NewPipeDatabase.validateImportDatabase(context, staged.fileName.toString())
                val rollback = manager.replaceDb(staged)
                manager.finishDbReplacement(rollback)
            } finally {
                manager.discardStagedDb(staged)
            }

            val restored = Room.databaseBuilder(context, AppDatabase::class.java, restoredName).build()
            try {
                val restoredGroups = restored.feedGroupDAO()
                assertEquals(
                    setOf(firstPlaylist, otherServicePlaylist),
                    restoredGroups.getRemotePlaylistIdsForGroupForProfile(firstProfile, firstGroup).toSet()
                )
                assertEquals(
                    listOf(secondPlaylist),
                    restoredGroups.getRemotePlaylistIdsForGroupForProfile(secondProfile, secondGroup)
                )
                assertEquals(
                    listOf(firstChannel),
                    restoredGroups.getSubscriptionIdsForDirectForProfile(firstProfile, firstGroup)
                )
                assertEquals(
                    listOf(secondChannel),
                    restoredGroups.getSubscriptionIdsForDirectForProfile(secondProfile, secondGroup)
                )
                assertTrue(restoredGroups.getRemotePlaylistIdsForGroupForProfile(firstProfile, secondGroup).isEmpty())
                assertTrue(restoredGroups.getRemotePlaylistIdsForGroupForProfile(secondProfile, firstGroup).isEmpty())
                val restoredPlaylists = restored.playlistRemoteDAO()
                assertEquals(
                    setOf(0, 1),
                    restoredPlaylists.getAllDirectForProfile(firstProfile).map { it.serviceId }.toSet()
                )
                assertEquals(
                    listOf(secondPlaylist),
                    restoredPlaylists.getAllDirectForProfile(secondProfile).map { it.uid }
                )
                restored.query("PRAGMA foreign_key_check", null).use {
                    assertFalse(it.moveToFirst())
                }
                assertEquals(1, restoredPlaylists.deletePlaylistForProfile(firstProfile, firstPlaylist))
                assertEquals(
                    listOf(otherServicePlaylist),
                    restoredGroups.getRemotePlaylistIdsForGroupForProfile(firstProfile, firstGroup)
                )
                assertEquals(
                    listOf(secondPlaylist),
                    restoredGroups.getRemotePlaylistIdsForGroupForProfile(secondProfile, secondGroup)
                )
            } finally {
                restored.close()
            }
        } finally {
            source.close()
            context.deleteDatabase(restoredName)
            SQLiteDatabase.deleteDatabase(snapshot)
            zip.delete()
        }
    }
}
