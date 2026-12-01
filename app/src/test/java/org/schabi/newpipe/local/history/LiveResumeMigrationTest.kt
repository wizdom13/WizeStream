/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.app.Application
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.database.Migrations

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LiveResumeMigrationTest {
    @Test fun migrationPreservesVodAndSeparatesLiveCheckpointsByProfileWithCascadeDeletion() {
        val config = SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
            .name(null)
            .callback(object : SupportSQLiteOpenHelper.Callback(36) {
                override fun onConfigure(db: SupportSQLiteDatabase) {
                    db.setForeignKeyConstraintsEnabled(true)
                }
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE streams (uid INTEGER PRIMARY KEY, stream_type TEXT NOT NULL)")
                    db.execSQL("CREATE TABLE stream_state (profile_id TEXT NOT NULL, stream_id INTEGER NOT NULL, progress_time INTEGER NOT NULL, PRIMARY KEY(profile_id, stream_id))")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        FrameworkSQLiteOpenHelperFactory().create(config).use { helper ->
            val db = helper.writableDatabase
            db.execSQL("INSERT INTO streams VALUES (1, 'VIDEO_STREAM'), (2, 'LIVE_STREAM'), (3, 'AUDIO_LIVE_STREAM')")
            db.execSQL("INSERT INTO stream_state VALUES ('viewer-a', 1, 45000), ('viewer-a', 2, 60000), ('viewer-b', 3, 90000)")
            Migrations.MIGRATION_36_37.migrate(db)
            db.query("SELECT profile_id, stream_id, progress_time FROM stream_state").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("viewer-a", cursor.getString(0))
                assertEquals(1L, cursor.getLong(1))
                assertEquals(45_000L, cursor.getLong(2))
                assertFalse(cursor.moveToNext())
            }
            db.query("SELECT * FROM live_resume_states").use { assertEquals(0, it.count) }
            db.execSQL("INSERT INTO live_resume_states VALUES ('viewer-a', 2, 100000, 140000, 150000), ('viewer-b', 2, 100000, 145000, 150000)")
            db.query("SELECT * FROM live_resume_states").use { assertEquals(2, it.count) }
            db.execSQL("DELETE FROM streams WHERE uid = 2")
            db.query("SELECT * FROM live_resume_states").use { assertEquals(0, it.count) }
        }
    }
}
