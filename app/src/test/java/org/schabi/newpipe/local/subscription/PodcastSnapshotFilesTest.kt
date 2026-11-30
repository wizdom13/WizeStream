/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.schabi.newpipe.extractor.services.rss.RssEnclosure
import org.schabi.newpipe.extractor.services.rss.RssEpisode
import org.schabi.newpipe.extractor.services.rss.RssEpisodeSnapshot
import org.schabi.newpipe.extractor.services.rss.RssFeed
import org.schabi.newpipe.extractor.services.rss.RssFeedMetadata
import org.schabi.newpipe.settings.export.BackupFileLocator

class PodcastSnapshotFilesTest {
    @get:Rule val temporary = TemporaryFolder()
    private val first = "00000000-0000-0000-0000-000000000000"
    private val second = "11111111-1111-1111-1111-111111111111"
    private val feed = RssFeedMetadata("https://example.org/podcast.xml", "A show", "About this show", null, "https://example.org/", "A host")

    @Test
    fun episodesMissingFromCurrentFeedRemainPlayableAfterRestartAndMediaUrlChangesUpdateOneIdentity() {
        val directory = File(temporary.root, "episodes")
        val files = PodcastSnapshotFiles(directory) { true }
        val original = episode("old-guid", "https://cdn.example.org/old.mp3")
        files.capture(first).save(RssFeed(feed, listOf(original, episode("new-guid"))))
        val updated = episode("new-guid", "https://cdn.example.org/new-location.mp3")
        files.capture(first).save(RssFeed(feed, listOf(updated)))

        val reopened = PodcastSnapshotFiles(directory) { true }
        assertEquals(original, reopened.capture(first).load(feed.url, original.id)?.episode)
        assertEquals(updated, reopened.capture(first).load(feed.url, updated.id)?.episode)
        assertEquals(2, countRows(reopened))
    }

    @Test
    fun capturedStoreCannotReadAnotherProfileOrRecreateADeletedProfile() {
        val profiles = mutableSetOf(first, second)
        val files = PodcastSnapshotFiles(File(temporary.root, "episodes")) { it in profiles }
        val pending = files.capture(first)
        pending.save(RssFeed(feed, listOf(episode("guid"))))
        assertNull(files.capture(second).load(feed.url, "guid"))
        profiles.remove(first)
        files.forgetProfile(first)
        pending.save(RssFeed(feed, listOf(episode("late-guid"))))
        assertNull(pending.load(feed.url, "guid"))
        assertEquals(0, countRows(files))
        assertFalse(File(temporary.root, "episodes/$first").exists())
    }

    @Test
    fun streamingZipRoundTripRetainsProfilesAndRejectsWritesStartedBeforeRestore() {
        val root = File(temporary.root, "episodes")
        val files = PodcastSnapshotFiles(root) { true }
        val pending = files.capture(first)
        pending.save(RssFeed(feed, listOf(episode("saved"))))
        files.capture(second).save(RssFeed(feed, listOf(episode("other"))))
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { assertTrue(PodcastEpisodeBackup.exportIfPresent(files, it)) }

        ZipInputStream(output.toByteArray().inputStream()).use { input ->
            assertEquals(BackupFileLocator.FILE_NAME_PODCAST_EPISODES, input.nextEntry.name)
            PodcastEpisodeBackup.stage(files, input).use { restore ->
                pending.save(RssFeed(feed, listOf(episode("before-apply"))))
                assertEquals("before-apply", pending.load(feed.url, "before-apply")?.episode?.id)
                restore.apply()
                assertTrue(File(temporary.root, "episodes.previous").isDirectory)
                assertNull(pending.load(feed.url, "saved"))
                pending.save(RssFeed(feed, listOf(episode("stale"))))
                files.capture(first).save(RssFeed(feed, listOf(episode("during-transaction"))))
                restore.commit()
            }
        }
        assertNull(files.capture(first).load(feed.url, "stale"))
        assertNull(files.capture(first).load(feed.url, "before-apply"))
        assertNull(files.capture(first).load(feed.url, "during-transaction"))
        assertEquals(episode("saved"), files.capture(first).load(feed.url, "saved")?.episode)
        assertEquals(episode("other"), files.capture(second).load(feed.url, "other")?.episode)
        assertEquals(2, countRows(files))
        assertFalse(File(temporary.root, "episodes.previous").exists())
        assertNoStagingDirectories()
    }

    @Test
    fun stagingPreservesLiveDataAndFiltersProfilesOnlyAfterPreferencesHaveBeenRestored() {
        val profiles = mutableSetOf(first)
        val files = PodcastSnapshotFiles(File(temporary.root, "episodes")) { it in profiles }
        files.capture(first).save(RssFeed(feed, listOf(episode("original"))))
        val input = jsonl(first to episode("excluded"), second to episode("imported")).inputStream()
        PodcastEpisodeBackup.stage(files, input).use { restore ->
            assertEquals("original", files.capture(first).load(feed.url, "original")?.episode?.id)
            assertNull(files.capture(first).load(feed.url, "excluded"))
            profiles.clear()
            profiles.add(second)
            restore.apply()
            assertEquals("imported", files.capture(second).load(feed.url, "imported")?.episode?.id)
            restore.commit()
        }
        profiles.add(first)
        assertNull(files.capture(first).load(feed.url, "excluded"))
        assertEquals(1, countRows(files))
    }

    @Test
    fun rollbackRestoresTheOriginalDirectoryAndInvalidatesHandlesFromBothGenerations() {
        val profiles = mutableSetOf(first)
        val files = PodcastSnapshotFiles(File(temporary.root, "episodes")) { it in profiles }
        val before = files.capture(first)
        before.save(RssFeed(feed, listOf(episode("original"))))
        PodcastEpisodeBackup.stage(files, jsonl(second to episode("imported")).inputStream()).use { restore ->
            profiles.clear()
            profiles.add(second)
            restore.apply()
            val during = files.capture(second)
            assertEquals("imported", during.load(feed.url, "imported")?.episode?.id)
            // The caller rolls preferences back before restoring the old snapshot directory.
            profiles.clear()
            profiles.add(first)
            restore.rollback()
            assertNull(before.load(feed.url, "original"))
            assertNull(during.load(feed.url, "imported"))
            assertEquals("original", files.capture(first).load(feed.url, "original")?.episode?.id)
            restore.rollback()
        }
        profiles.add(second)
        assertNull(files.capture(second).load(feed.url, "imported"))
        assertEquals(1, countRows(files))
        assertFalse(File(temporary.root, "episodes.previous").exists())
        assertNoStagingDirectories()
    }

    @Test
    fun closingUncommittedPlansDiscardsStagingOrRollsBackTheAppliedStore() {
        val files = PodcastSnapshotFiles(File(temporary.root, "episodes")) { true }
        files.capture(first).save(RssFeed(feed, listOf(episode("original"))))
        PodcastEpisodeBackup.stage(files, jsonl(first to episode("imported")).inputStream()).close()
        assertEquals("original", files.capture(first).load(feed.url, "original")?.episode?.id)
        assertNoStagingDirectories()
        PodcastEpisodeBackup.stage(files, jsonl(first to episode("imported")).inputStream()).use { it.apply() }
        assertEquals("original", files.capture(first).load(feed.url, "original")?.episode?.id)
        assertNull(files.capture(first).load(feed.url, "imported"))
        assertNoStagingDirectories()
    }

    @Test
    fun malformedLateRecordLeavesLiveMetadataUntouchedAndRemovesAlreadyStagedFiles() {
        val files = PodcastSnapshotFiles(File(temporary.root, "episodes")) { true }
        files.capture(first).save(RssFeed(feed, listOf(episode("original"))))
        val broken = jsonl(first to episode("valid")) + """{"version":2}""".toByteArray()
        assertThrows(IOException::class.java) { PodcastEpisodeBackup.stage(files, broken.inputStream()) }
        assertEquals("original", files.capture(first).load(feed.url, "original")?.episode?.id)
        assertNull(files.capture(first).load(feed.url, "valid"))
        assertNoStagingDirectories()
    }

    @Test
    fun interruptedDirectoryReplacementRecoversPreviousMetadataAndClearsAbandonedStaging() {
        val root = File(temporary.root, "episodes")
        val files = PodcastSnapshotFiles(root) { true }
        files.capture(first).save(RssFeed(feed, listOf(episode("saved"))))
        assertTrue(root.renameTo(File(temporary.root, "episodes.previous")))
        assertTrue(File(temporary.root, "episodes.import-abandoned").mkdirs())
        assertEquals("saved", PodcastSnapshotFiles(root) { true }.capture(first).load(feed.url, "saved")?.episode?.id)
        assertNoStagingDirectories()
    }

    @Test
    fun completedLiveDirectorySurvivesProcessRestartBeforeOldDirectoryCleanup() {
        val root = File(temporary.root, "episodes")
        val files = PodcastSnapshotFiles(root) { true }
        files.capture(first).save(RssFeed(feed, listOf(episode("old"))))
        PodcastEpisodeBackup.stage(files, jsonl(first to episode("new")).inputStream()).apply()
        val restarted = PodcastSnapshotFiles(root) { true }
        assertEquals("new", restarted.capture(first).load(feed.url, "new")?.episode?.id)
        assertNull(restarted.capture(first).load(feed.url, "old"))
        assertFalse(File(temporary.root, "episodes.previous").exists())
    }

    @Test
    fun exportWritesEachRecordBeforeReadingTheRemainingSnapshots() {
        val root = File(temporary.root, "episodes")
        val files = PodcastSnapshotFiles(root) { true }
        files.capture(first).save(RssFeed(feed, listOf(episode("one"), episode("two"), episode("three"))))
        var emitted = false
        val output = object : OutputStream() {
            override fun write(value: Int) = Unit
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                if (emitted) return
                var emittedId: String? = null
                PodcastEpisodeBackup.readRecords(bytes.copyOfRange(offset, offset + length).inputStream()) { emittedId = it.snapshot.episode.id }
                emitted = true
                // A reader that eagerly collected all models would never observe this damage.
                root.walkTopDown().filter { it.isFile && it.extension == "json" }.forEach { file ->
                    if (PodcastSnapshotCodec.decode(file.readBytes()).episode.id != emittedId) file.writeText("invalid")
                }
            }
        }
        assertThrows(IOException::class.java) { PodcastEpisodeBackup.writeRecords(files, output) }
        assertTrue(emitted)
    }

    @Test
    fun readerDeliversRecordsBeforeRequestingTheNextRecord() {
        var consumed = 0
        val source = recordSource(500, { assertEquals(it, consumed) }) { index ->
            jsonl(first to episode("episode-$index").copy(description = "x".repeat(16 * 1024)))
        }
        PodcastEpisodeBackup.readRecords(source) {
            assertEquals("episode-$consumed", it.snapshot.episode.id)
            consumed++
        }
        assertEquals(500, consumed)
    }

    @Test
    fun backupAndRestoreAboveTheOld64MiBLimitStreamThroughFiles() {
        val source = PodcastSnapshotFiles(File(temporary.root, "source")) { true }
        val description = "x".repeat(32768)
        val largeFeed = feed.copy(description = description)
        source.capture(first).save(RssFeed(largeFeed, (0 until 1050).map { episode("episode-$it").copy(description = description) }))
        val zip = File(temporary.root, "large.zip")
        ZipOutputStream(zip.outputStream().buffered()).use { assertTrue(PodcastEpisodeBackup.exportIfPresent(source, it)) }
        var uncompressedBytes = 0L
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            assertEquals(BackupFileLocator.FILE_NAME_PODCAST_EPISODES, input.nextEntry.name)
            val counting = object : InputStream() {
                override fun read(): Int = input.read().also { if (it >= 0) uncompressedBytes++ }
                override fun read(bytes: ByteArray, offset: Int, length: Int): Int = input.read(bytes, offset, length).also {
                    if (it > 0) uncompressedBytes += it
                }
            }
            val destination = PodcastSnapshotFiles(File(temporary.root, "destination")) { true }
            PodcastEpisodeBackup.stage(destination, counting).use {
                it.apply()
                it.commit()
            }
            assertEquals(1050, countRows(destination))
            assertEquals(description, destination.capture(first).load(feed.url, "episode-1049")?.episode?.description)
        }
        assertTrue(uncompressedBytes > 64L * 1024 * 1024)
    }

    @Test
    fun readerAndWriterEnforceTheSameAggregateAndRecordLimits() {
        val files = PodcastSnapshotFiles(File(temporary.root, "episodes")) { true }
        files.capture(first).save(RssFeed(feed, listOf(episode("one"), episode("two"))))
        val input = jsonl(first to episode("one"), first to episode("two"))
        for (limits in listOf(PodcastEpisodeBackup.Limits(records = 1), PodcastEpisodeBackup.Limits(bytes = input.size - 1L))) {
            assertThrows(IOException::class.java) {
                PodcastEpisodeBackup.stage(files, input.inputStream(), limits)
            }
            assertThrows(IOException::class.java) {
                PodcastEpisodeBackup.writeRecords(files, ByteArrayOutputStream(), limits)
            }
            assertEquals(2, countRows(files))
            assertNoStagingDirectories()
        }
    }

    @Test
    fun backupRejectsUnsafeProfilesOversizeRecordsAndUnboundedEpisodeFields() {
        val snapshot = RssEpisodeSnapshot(feed, episode("saved"))
        assertThrows(IOException::class.java) {
            PodcastEpisodeBackup.encodeRecord(PodcastSnapshotFiles.BackupRow("../../elsewhere", snapshot))
        }
        assertThrows(IOException::class.java) {
            PodcastEpisodeBackup.readRecords(ByteArray(PodcastEpisodeBackup.MAX_RECORD_BYTES + 1) { 'x'.code.toByte() }.inputStream()) {}
        }
        assertThrows(IOException::class.java) { PodcastSnapshotCodec.encode(snapshot.copy(episode = snapshot.episode.copy(description = "x".repeat(32769)))) }
        assertThrows(IOException::class.java) { PodcastSnapshotCodec.decode(ByteArray(PodcastSnapshotCodec.MAX_BYTES + 1)) }
    }

    @Test
    fun emptyBackupsHaveNoEpisodeEntryAndAnEmptyRestoreClearsThePreviousStore() {
        val files = PodcastSnapshotFiles(File(temporary.root, "episodes")) { true }
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { assertFalse(PodcastEpisodeBackup.exportIfPresent(files, it)) }
        ZipInputStream(output.toByteArray().inputStream()).use { assertNull(it.nextEntry) }
        files.capture(first).save(RssFeed(feed, listOf(episode("saved"))))
        PodcastEpisodeBackup.stage(files, ByteArray(0).inputStream()).use {
            it.apply()
            it.commit()
        }
        assertNull(files.capture(first).load(feed.url, "saved"))
        assertEquals(0, countRows(files))
    }

    private fun jsonl(vararg rows: Pair<String, RssEpisode>): ByteArray = ByteArrayOutputStream().use { output ->
        rows.forEach { (profile, episode) ->
            output.write(PodcastEpisodeBackup.encodeRecord(PodcastSnapshotFiles.BackupRow(profile, RssEpisodeSnapshot(feed, episode))))
            output.write('\n'.code)
        }
        output.toByteArray()
    }

    private fun countRows(files: PodcastSnapshotFiles): Int {
        var count = 0
        files.forEachRow { count++ }
        return count
    }

    private fun assertNoStagingDirectories() {
        assertFalse(temporary.root.listFiles().orEmpty().any { it.name.startsWith("episodes.import-") })
    }

    private fun recordSource(count: Int, beforeRecord: (Int) -> Unit, record: (Int) -> ByteArray): InputStream = object : InputStream() {
        private var index = 0
        private var current = ByteArray(0)
        private var offset = 0
        override fun read(): Int {
            val byte = ByteArray(1)
            return if (read(byte, 0, 1) < 0) -1 else byte[0].toInt() and 0xff
        }
        override fun read(bytes: ByteArray, start: Int, length: Int): Int {
            if (length == 0) return 0
            if (offset == current.size) {
                if (index == count) return -1
                beforeRecord(index)
                current = record(index++)
                offset = 0
            }
            val size = minOf(length, current.size - offset)
            current.copyInto(bytes, start, offset, offset + size)
            offset += size
            return size
        }
    }

    private fun episode(id: String, mediaUrl: String = "https://cdn.example.org/$id.mp3") = RssEpisode(
        id, "Episode $id", "An episode", "https://example.org/episodes/$id", null, "A host",
        "2026-11-30T08:00:00Z", 1800, listOf(RssEnclosure(mediaUrl, "audio/mpeg", 123456))
    )
}
