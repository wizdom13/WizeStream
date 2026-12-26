/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.service

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.download.imports.ImportedDownload
import org.schabi.newpipe.download.imports.ImportedFile
import us.shandian.giga.get.MetadataOnlyFinishedMission

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ImportedDownloadListTest {
    @Test
    fun importedDownloadsAreSearchableButNeverOwnedOrClearedAsManagedFiles() {
        val app = RuntimeEnvironment.getApplication()
        val manager = DownloadManager(app, Handler(Looper.getMainLooper()), null, null)
        val list = manager.iterator
        val tree = DocumentsContract.buildTreeDocumentUri("downloads.test", "folder")
        val entries = listOf("first", "second").map { name ->
            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, name)
            ImportedDownload(app, "owner", ImportedFile(uri, "$name.mp3", "audio/mpeg", 42, 100))
        }
        list.setAdditionalFinishedMissions(listOf(MetadataOnlyFinishedMission("1", "https://example.org", "remote.mp3", "audio/mpeg", 10, 50, 'a')))
        list.setImportedDownloads(entries)
        list.start()
        list.end()
        assertEquals(4, list.oldListSize)
        assertTrue(list.hasFinishedMissions())
        assertFalse(list.hasLocalFinishedMissions())
        assertTrue(manager.finishedMissionsSnapshot.isEmpty())
        manager.forgetFinishedDownloads()
        list.setSearchQuery("second")
        list.start()
        list.end()
        assertEquals(2, list.oldListSize)
        assertEquals(entries[1], list.getItem(1).mission)
        list.setImportedDownloads(emptyList())
        list.start()
        list.end()
        assertEquals(0, list.oldListSize)
    }
}
