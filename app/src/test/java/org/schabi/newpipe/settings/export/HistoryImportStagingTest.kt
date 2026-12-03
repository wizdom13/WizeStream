/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import android.app.Application
import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HistoryImportStagingTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    @After
    fun clearStaging() {
        File(context.cacheDir, "history-import-previews").deleteRecursively()
    }

    @Test
    fun previewSurvivesRecreationAndCannotBeAppliedToAnotherProfile() {
        val saved = staged(1000)
        val first = HistoryImportStaging(context) { 1000 }
        val token = first.save(saved)
        val recreated = HistoryImportStaging(context) { 1001 }
        assertEquals(saved, recreated.load(token, "target"))
        assertThrows(IllegalArgumentException::class.java) { recreated.load(token, "other") }
        assertThrows(IllegalArgumentException::class.java) { recreated.load("../outside", "target") }
        recreated.delete(token)
        assertThrows(java.io.FileNotFoundException::class.java) { recreated.load(token, "target") }
    }

    @Test
    fun expiredPreviewsCannotMutateHistoryAndOnlyFourAreRetained() {
        val staging = HistoryImportStaging(context) { 1000 }
        val tokens = (1..5).map { index ->
            staging.save(staged(1000)).also { token ->
                File(context.cacheDir, "history-import-previews/$token.json").setLastModified(index.toLong())
            }
        }
        assertNotEquals(tokens[0], tokens[1])
        assertFalse(File(context.cacheDir, "history-import-previews/${tokens.first()}.json").exists())
        assertEquals(4, File(context.cacheDir, "history-import-previews").listFiles()!!.count { it.extension == "json" })
        assertEquals(staged(1000), staging.load(tokens.last(), "target"))
        val expired = HistoryImportStaging(context) { 1001 + HistoryImportStaging.MAX_AGE_MILLIS }
        assertThrows(IllegalArgumentException::class.java) { expired.load(tokens.last(), "target") }
    }

    @Test
    fun interruptedWritesAreRemovedAndBackupOnlyStagesCountTowardTheLimit() {
        val staging = HistoryImportStaging(context) { 1000 }
        val token = staging.save(staged(1000))
        val directory = File(context.cacheDir, "history-import-previews")
        val base = File(directory, "$token.json")
        val backup = File(directory, "$token.json.bak")
        assertEquals(true, base.renameTo(backup))
        val interrupted = File(directory, "${UUID.randomUUID()}.json.new").apply { writeText("unfinished") }
        staging.save(staged(1000))
        assertFalse(interrupted.exists())
        assertEquals(staged(1000), staging.load(token, "target"))
    }

    private fun staged(time: Long) = StagedHistoryImport(
        profileId = "target",
        archive = HistoryArchive(searches = listOf(ArchivedSearch(0, "Original file contents", 1))),
        filter = HistoryTransferFilter(watches = false),
        preview = HistoryImportPreview(1, 0, 0, 0, 0, 1, 1, "0".repeat(64)),
        createdAtEpochMillis = time
    )
}
