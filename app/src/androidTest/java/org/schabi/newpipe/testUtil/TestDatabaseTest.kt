package org.schabi.newpipe.testUtil

import android.content.Context
import androidx.preference.PreferenceManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.history.HistoryRecordManager
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager

class TestDatabaseTest {
    @get:Rule
    val originalDatabase = TestDatabase()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun consecutiveFixturesRestoreThePreviousDatabaseWithoutSharingRows() {
        insertStream(originalDatabase.database, "Original")
        repeat(2) { index ->
            val fixture = TestDatabase()
            fixture.apply(
                object : Statement() {
                    override fun evaluate() {
                        assertSame(fixture.database, NewPipeDatabase.getInstance(context))
                        assertNull(fixture.database.streamDAO().getStreamDirect(0, URL))
                        insertStream(fixture.database, "Fixture $index")
                        assertEquals("Fixture $index", fixture.database.streamDAO().getStreamDirect(0, URL)?.title)
                    }
                },
                Description.EMPTY
            ).evaluate()

            assertFalse(fixture.database.isOpen)
            assertOriginalDatabaseRestored()
        }
    }

    @Test
    fun failingFixturesAlsoRestoreThePreviousDatabase() {
        insertStream(originalDatabase.database, "Original")
        val fixture = TestDatabase()
        val failure = AssertionError("fixture failure")
        try {
            fixture.apply(
                object : Statement() {
                    override fun evaluate() {
                        insertStream(fixture.database, "Failed fixture")
                        throw failure
                    }
                },
                Description.EMPTY
            ).evaluate()
            fail("Expected the fixture failure")
        } catch (actual: AssertionError) {
            assertSame(failure, actual)
        }

        assertFalse(fixture.database.isOpen)
        assertOriginalDatabaseRestored()
    }

    @Test
    fun manualFixturesRestoreThePreviousDatabaseBeforeTheNextPlaybackHistoryRead() {
        insertStream(originalDatabase.database, "Original")
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val previousIncognito = preferences.all[IncognitoMode.KEY] as? Boolean
        preferences.edit().putBoolean(IncognitoMode.KEY, false).commit()
        try {
            repeat(2) { index ->
                val fixture = TestDatabase.createReplacingNewPipeDatabase()
                try {
                    insertStream(fixture, "Manual fixture $index")
                } finally {
                    TestDatabase.closeReplacingNewPipeDatabase(fixture)
                }

                assertFalse(fixture.isOpen)
                assertOriginalDatabaseRestored()
                val nextItem = PlayQueueItem.localMedia("Next playback", "file:///fixture-$index.mp4", 60, "", "", "", "video/mp4", -1, true, null)
                assertNull(HistoryRecordManager(context).loadStreamState(nextItem).blockingGet())
                assertNull(originalDatabase.database.streamDAO().getStreamDirect(nextItem.serviceId, nextItem.url))
                val streamId = originalDatabase.database.streamDAO().upsert(StreamEntity(nextItem))
                originalDatabase.database.streamStateDAO().upsert(
                    StreamStateEntity(streamId, 30_000L, ProfileManager.getActiveProfileId(context))
                )
                assertEquals(30_000L, HistoryRecordManager(context).loadStreamState(nextItem).blockingGet()?.progressMillis)
            }
        } finally {
            preferences.edit().apply {
                previousIncognito?.let { putBoolean(IncognitoMode.KEY, it) } ?: remove(IncognitoMode.KEY)
            }.commit()
        }
    }

    @Test
    fun nestedManualFixturesCanCloseOutOfOrderWithoutRestoringAClosedDatabase() {
        insertStream(originalDatabase.database, "Original")
        val outer = TestDatabase.createReplacingNewPipeDatabase()
        val inner = TestDatabase.createReplacingNewPipeDatabase()
        try {
            insertStream(outer, "Outer")
            insertStream(inner, "Inner")
            TestDatabase.closeReplacingNewPipeDatabase(outer)

            assertFalse(outer.isOpen)
            assertSame(inner, NewPipeDatabase.getInstance(context))
            assertEquals("Inner", NewPipeDatabase.getInstance(context).streamDAO().getStreamDirect(0, URL)?.title)

            TestDatabase.closeReplacingNewPipeDatabase(inner)
            assertFalse(inner.isOpen)
            assertOriginalDatabaseRestored()
        } finally {
            TestDatabase.closeReplacingNewPipeDatabase(inner)
            TestDatabase.closeReplacingNewPipeDatabase(outer)
        }
        assertOriginalDatabaseRestored()
    }

    @Test
    fun cleanupPreservesAPreviousDatabaseThatHasNotOpenedYet() {
        val previous = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        assertFalse(previous.isOpen)
        replaceDatabase(previous)
        try {
            val fixture = TestDatabase.createReplacingNewPipeDatabase()
            TestDatabase.closeReplacingNewPipeDatabase(fixture)

            assertSame(previous, NewPipeDatabase.getInstance(context))
            insertStream(NewPipeDatabase.getInstance(context), "Opened after restoration")
            assertTrue(previous.isOpen)
            assertEquals("Opened after restoration", previous.streamDAO().getStreamDirect(0, URL)?.title)
        } finally {
            replaceDatabase(originalDatabase.database)
            previous.close()
        }
    }

    @Test
    fun cleanupDoesNotReplaceAnUnrelatedNewerDatabase() {
        val fixture = TestDatabase.createReplacingNewPipeDatabase()
        val replacement = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            insertStream(fixture, "Retired fixture")
            replaceDatabase(replacement)
            TestDatabase.closeReplacingNewPipeDatabase(fixture)

            assertFalse(fixture.isOpen)
            assertSame(replacement, NewPipeDatabase.getInstance(context))
            insertStream(NewPipeDatabase.getInstance(context), "Replacement")
            assertEquals("Replacement", replacement.streamDAO().getStreamDirect(0, URL)?.title)
        } finally {
            TestDatabase.closeReplacingNewPipeDatabase(fixture)
            replaceDatabase(originalDatabase.database)
            replacement.close()
        }
    }

    @Test
    fun cleanupRestoresAnUninitializedSingletonWithoutOpeningAnotherDatabase() {
        replaceDatabase(null)
        var fixture: AppDatabase? = null
        try {
            fixture = TestDatabase.createReplacingNewPipeDatabase()
            insertStream(fixture, "Temporary")
            TestDatabase.closeReplacingNewPipeDatabase(fixture)

            assertFalse(fixture.isOpen)
            synchronized(NewPipeDatabase::class.java) {
                assertNull(databaseField.get(null))
            }
        } finally {
            fixture?.let { TestDatabase.closeReplacingNewPipeDatabase(it) }
            replaceDatabase(originalDatabase.database)
        }
    }

    private fun replaceDatabase(database: AppDatabase?) {
        synchronized(NewPipeDatabase::class.java) {
            databaseField.set(null, database)
        }
    }

    private fun assertOriginalDatabaseRestored() {
        assertSame(originalDatabase.database, NewPipeDatabase.getInstance(context))
        assertEquals("Original", NewPipeDatabase.getInstance(context).streamDAO().getStreamDirect(0, URL)?.title)
    }

    private fun insertStream(database: AppDatabase, title: String) {
        database.streamDAO().insert(
            StreamEntity(serviceId = 0, url = URL, title = title, streamType = StreamType.VIDEO_STREAM, duration = 60, uploader = "Channel")
        )
    }

    companion object {
        private const val URL = "https://example.com/fixture-video"
        private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    }
}
