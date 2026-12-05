/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.preference.PreferenceManager
import androidx.room.Room
import androidx.room.RoomDatabase
import com.grack.nanojson.JsonParser
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.Migrations
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.radio.RadioStation
import org.schabi.newpipe.local.radio.RadioStationStore
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.recommendations.LocalRecommendations
import org.schabi.newpipe.settings.export.BackupFileLocator
import org.schabi.newpipe.settings.export.ImportExportManager
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.io.FileStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ManualDatabaseBackupTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val databaseName = "manual-backup-source.db"
    private lateinit var database: AppDatabase
    private lateinit var manager: ImportExportManager
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null

    @Before
    fun setUp() {
        database = Room.databaseBuilder(context, AppDatabase::class.java, databaseName)
            .allowMainThreadQueries()
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
        database.openHelper.writableDatabase.query("PRAGMA wal_autocheckpoint=0").use { assertTrue(it.moveToFirst()) }
        manager = ImportExportManager(BackupFileLocator(context))
    }

    @After
    fun tearDown() {
        databaseField.set(null, previousDatabase)
        database.close()
        context.deleteDatabase(databaseName)
    }

    @Test
    fun exportKeepsCommittedWalRowsStableWhileTheLiveDatabaseChanges() {
        database.streamDAO().upsert(stream("saved", "Before backup"))
        assertTrue(File(context.getDatabasePath(databaseName).path + "-wal").length() > 0)
        PreferenceManager.getDefaultSharedPreferences(context).edit().putString("backup-test", "settings kept").commit()
        context.getSharedPreferences(LocalRecommendations.PREFERENCES, Context.MODE_PRIVATE)
            .edit().putString("backup-model", "recommendations kept").commit()
        val profile = ProfileManager.getActiveProfileId(context)
        assertTrue(RadioStationStore(context, profile).setFavorite(RadioStation("Backup radio", "https://radio.example/saved"), true))
        val before = temporarySnapshots()
        val output = File.createTempFile("backup-output-test-", ".zip", context.cacheDir)
        val extracted = File.createTempFile("backup-restored-test-", ".db", context.cacheDir)
        val file = mock(StoredFileHelper::class.java)
        `when`(file.openAndTruncateStream()).thenAnswer {
            // Opening the destination happens after the snapshot, but before ZIP reads its bytes.
            database.streamDAO().upsert(stream("saved", "Changed while exporting"))
            database.streamDAO().upsert(stream("later", "Added while exporting"))
            database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { assertTrue(it.moveToFirst()) }
            FileStream(output)
        }
        `when`(file.stream).thenAnswer { FileStream(output) }
        try {
            manager.exportDatabaseSnapshot(context, file)

            assertEquals(before, temporarySnapshots())
            assertTrue(database.isOpen)
            ZipFile(output).use { zip ->
                zip.getInputStream(zip.getEntry(BackupFileLocator.FILE_NAME_DB)).use { source ->
                    extracted.outputStream().use { source.copyTo(it) }
                }
                val preferences = zip.getInputStream(zip.getEntry(BackupFileLocator.FILE_NAME_JSON_PREFS)).use { JsonParser.`object`().from(it) }
                assertEquals("settings kept", preferences.getString("backup-test"))
                val recommendations = zip.getInputStream(zip.getEntry(BackupFileLocator.FILE_NAME_LOCAL_RECOMMENDATIONS)).use { JsonParser.`object`().from(it) }
                assertEquals("recommendations kept", recommendations.getString("backup-model"))
                val radio = zip.getInputStream(zip.getEntry(BackupFileLocator.FILE_NAME_RADIO_LIBRARIES)).bufferedReader().useLines { lines ->
                    lines.map { JsonParser.`object`().from(it) }.single { it.getString("profileId") == profile }
                }
                assertEquals(1, radio.getInt("version"))
                val stations = radio.getArray("library")
                assertEquals(1, stations.size)
                assertEquals("Backup radio", stations.getObject(0).getString("name"))
                assertEquals("https://radio.example/saved", stations.getObject(0).getString("url"))
                assertTrue(zip.getEntry(BackupFileLocator.FILE_NAME_TV_LIBRARIES) != null)
                val manifest = zip.getInputStream(zip.getEntry(BackupFileLocator.FILE_NAME_MANIFEST)).use { JsonParser.`object`().from(it) }
                assertTrue(manifest.getBoolean("includesRadioLibraries"))
                assertTrue(manifest.getBoolean("includesTvLibraries"))
            }
            SQLiteDatabase.openDatabase(extracted.path, null, SQLiteDatabase.OPEN_READONLY).use { restored ->
                assertEquals(Migrations.DB_VER_CURRENT, restored.version)
                restored.rawQuery("SELECT title FROM streams", null).use { rows ->
                    assertTrue(rows.moveToFirst())
                    assertEquals("Before backup", rows.getString(0))
                    assertFalse(rows.moveToNext())
                }
                restored.rawQuery("PRAGMA integrity_check", null).use { check ->
                    assertTrue(check.moveToFirst())
                    assertEquals("ok", check.getString(0))
                }
                restored.rawQuery("PRAGMA foreign_key_check", null).use { assertFalse(it.moveToFirst()) }
            }
            database.openHelper.writableDatabase.query("SELECT COUNT(*) FROM streams").use { rows ->
                assertTrue(rows.moveToFirst())
                assertEquals(2, rows.getInt(0))
            }
        } finally {
            output.delete()
            SQLiteDatabase.deleteDatabase(extracted)
        }
    }

    @Test
    fun destinationFailureRemovesTheSnapshotAndLeavesTheLiveDatabaseOpen() {
        database.streamDAO().upsert(stream("kept", "Still available"))
        val before = temporarySnapshots()
        val file = mock(StoredFileHelper::class.java)
        `when`(file.openAndTruncateStream()).thenThrow(IOException("Destination unavailable"))

        val error = assertThrows(IOException::class.java) { manager.exportDatabaseSnapshot(context, file) }

        assertEquals("Destination unavailable", error.message)
        assertEquals(before, temporarySnapshots())
        assertTrue(database.isOpen)
        database.streamDAO().upsert(stream("after failure", "Can still save"))
    }

    private fun temporarySnapshots(): Set<String> = context.cacheDir.listFiles().orEmpty()
        .filter { it.name.startsWith("manual-backup-") }
        .map { it.name }.toSet()

    private fun stream(url: String, title: String) = StreamEntity(
        serviceId = 0,
        url = "https://example.com/$url",
        title = title,
        streamType = StreamType.VIDEO_STREAM,
        duration = 60,
        uploader = "Uploader"
    )
}
