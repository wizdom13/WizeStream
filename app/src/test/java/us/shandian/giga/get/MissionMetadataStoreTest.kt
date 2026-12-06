/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.get

import android.app.Application
import java.io.File
import java.io.IOException
import java.io.ObjectOutputStream
import java.io.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.streams.io.StoredFileHelper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 35], application = Application::class)
class MissionMetadataStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun failedSerializationRetainsTheLastCompleteDownloadCheckpoint() {
        val file = File(temporaryFolder.root, "100")
        val mission = mission(64_000)
        assertTrue(MissionMetadataStore.write(file, mission))

        assertFalse(MissionMetadataStore.write(file, FailingSnapshot()))
        val restored = requireNotNull(MissionMetadataStore.read(file))
        assertEquals(64_000L, restored.done)
        assertEquals(mission.urls.toList(), restored.urls.toList())
        assertEquals(mission.storage.name, restored.storage.name)

        mission.done = 128_000
        assertTrue(MissionMetadataStore.write(file, mission))
        assertEquals(128_000L, MissionMetadataStore.read(file)?.done)
    }

    @Test
    fun previousSerializedFormatRemainsReadableAndBackupSidecarsAreDeduplicated() {
        val file = File(temporaryFolder.root, "101")
        ObjectOutputStream(file.outputStream()).use { it.writeObject(mission(1_024)) }
        assertNotNull(MissionMetadataStore.read(file))

        val backup = File(file.path + ".bak")
        assertTrue(file.renameTo(backup))
        val incomplete = File(file.path + ".new").apply { writeText("partial") }
        val orphan = File(temporaryFolder.root, "102.new").apply { writeText("partial") }
        assertTrue(MissionMetadataStore.exists(file))
        assertEquals(listOf(file), MissionMetadataStore.pendingFiles(temporaryFolder.root)?.toList())
        assertEquals(1_024L, MissionMetadataStore.read(file)?.done)
        assertTrue(MissionMetadataStore.delete(file))
        assertFalse(file.exists())
        assertFalse(backup.exists())
        assertFalse(incomplete.exists())
        assertTrue(orphan.exists())
    }

    @Test
    fun baseAndBackupAreOnePendingMissionAndDeletionRemovesEveryCheckpoint() {
        val file = temporaryFolder.newFile("103")
        File(file.path + ".bak").writeText("backup")
        File(file.path + ".new").writeText("new")
        assertEquals(listOf(file), MissionMetadataStore.pendingFiles(temporaryFolder.root)?.toList())
        assertTrue(MissionMetadataStore.delete(file))
        assertFalse(MissionMetadataStore.exists(file))
        assertTrue(MissionMetadataStore.pendingFiles(temporaryFolder.root).orEmpty().isEmpty())
    }

    private fun mission(bytes: Long): DownloadMission = DownloadMission(
        arrayOf("https://fixture.example/video"),
        StoredFileHelper(null, "video.mp4", "video/mp4", ""),
        'v',
        null
    ).apply {
        done = bytes
        source = "https://fixture.example/watch"
        timestamp = 100
    }

    private class FailingSnapshot : Serializable {
        @Suppress("unused")
        @Throws(IOException::class)
        private fun writeObject(output: ObjectOutputStream) {
            output.writeUTF("incomplete checkpoint")
            throw IOException("injected checkpoint write failure")
        }
    }
}
