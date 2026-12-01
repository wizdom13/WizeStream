/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.database.Cursor
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.AppDatabase

class DatabaseCheckpointTest {
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null
    private lateinit var cursor: Cursor

    @Before
    fun setUp() {
        val database = mock(AppDatabase::class.java)
        cursor = mock(Cursor::class.java)
        `when`(database.query("pragma wal_checkpoint(full)", null)).thenReturn(cursor)
        `when`(cursor.moveToFirst()).thenReturn(true)
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
    }

    @After
    fun tearDown() {
        databaseField.set(null, previousDatabase)
    }

    @Test
    fun completedCheckpointClosesItsCursor() {
        `when`(cursor.getInt(0)).thenReturn(0)

        NewPipeDatabase.checkpoint()

        verify(cursor).close()
    }

    @Test
    fun blockedCheckpointClosesItsCursorBeforePropagatingTheError() {
        `when`(cursor.getInt(0)).thenReturn(1)

        assertThrows(RuntimeException::class.java) { NewPipeDatabase.checkpoint() }

        verify(cursor).close()
    }
}
