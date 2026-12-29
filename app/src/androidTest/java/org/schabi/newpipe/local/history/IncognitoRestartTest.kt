/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.content.Context
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R

/** Three separate instrumentations on a disposable, initially empty emulator install. */
class IncognitoRestartTest {
    private companion object {
        val processMarker = UUID.randomUUID().toString()
    }

    @Test
    fun preservePublicHistoryAndJournalAcrossColdStarts() {
        val phase = InstrumentationRegistry.getArguments().getString("incognitoRestart")
        assumeTrue(phase in listOf("seed", "private", "verify"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val checkpoint = context.getSharedPreferences("incognito_restart_fixture", Context.MODE_PRIVATE)
        val history = HistoryRecordManager(context)
        val database = NewPipeDatabase.getInstance(context).openHelper.readableDatabase
        fun counts() = listOf("search_history", "history_sync_changes", "history_sync_records").map { table ->
            database.query("SELECT COUNT(*) FROM $table").use {
                check(it.moveToFirst())
                it.getLong(0)
            }
        }
        fun assertPublicOnly() {
            assertEquals(listOf("public fixture"), history.getRelatedSearches("", 20, 20).blockingFirst())
        }

        if (phase == "seed") {
            assertFalse(IncognitoMode.isEnabled(context))
            assertTrue(counts().all { it == 0L })
            check(prefs.edit().putBoolean(context.getString(R.string.enable_search_history_key), true).commit())
            history.onSearched(0, "public fixture").blockingGet()
            assertPublicOnly()
            val publicRows = counts()
            assertTrue(publicRows.all { it > 0L })
            check(checkpoint.edit().putString("rows", publicRows.toString()).commit())
            val pending = history.onSearched(0, "delayed fixture")
            IncognitoMode.setEnabled(context, true)
            pending.blockingGet()
        } else {
            assertFalse(checkpoint.getString("process", null) == processMarker)
            assertEquals(checkpoint.getString("rows", null), counts().toString())
            if (phase == "private") {
                assertTrue(IncognitoMode.isEnabled(context))
                history.onSearched(0, "private fixture").blockingGet()
                val pending = history.onSearched(0, "late private fixture")
                IncognitoMode.setEnabled(context, false)
                pending.blockingGet()
            }
            assertFalse(IncognitoMode.isEnabled(context))
            assertPublicOnly()
            assertEquals(checkpoint.getString("rows", null), counts().toString())
        }
        // Wait for pending preference writes before ending this process.
        check(prefs.edit().commit())
        check(checkpoint.edit().putString("process", processMarker).commit())
    }
}
