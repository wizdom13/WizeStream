/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.content.Context
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.schabi.newpipe.settings.export.BackupFileLocator
import org.schabi.newpipe.streams.io.StoredFileHelper
import org.schabi.newpipe.util.ZipHelper

/** Stream full episode history; the backup never retains a collection of snapshot models. */
object PodcastEpisodeBackup {
    internal const val MAX_BYTES = 1024L * 1024 * 1024
    internal const val MAX_RECORDS = 1_000_000

    // Preserve every valid 256 KiB snapshot, plus its fixed UUID/version JSON envelope.
    internal const val MAX_RECORD_BYTES = PodcastSnapshotCodec.MAX_BYTES + 256

    internal data class Limits(val bytes: Long = MAX_BYTES, val records: Int = MAX_RECORDS)

    @JvmStatic
    fun exportIfPresent(context: Context, archive: ZipOutputStream): Boolean = exportIfPresent(PodcastEpisodeStorage.files(context), archive)

    internal fun exportIfPresent(files: PodcastSnapshotFiles, archive: ZipOutputStream): Boolean {
        var opened = false
        try {
            return writeRecords(files, archive) {
                archive.putNextEntry(ZipEntry(BackupFileLocator.FILE_NAME_PODCAST_EPISODES))
                opened = true
            }
        } finally {
            if (opened) archive.closeEntry()
        }
    }

    internal fun writeRecords(files: PodcastSnapshotFiles, output: OutputStream, limits: Limits = Limits(), beforeFirst: () -> Unit = {}): Boolean {
        var count = 0
        var total = 0L
        files.forEachRow { row ->
            val bytes = encodeRecord(row)
            total += bytes.size + 1L
            if (total > limits.bytes || count >= limits.records) throw IOException("Podcast metadata exceeds backup limits")
            if (count == 0) beforeFirst()
            output.write(bytes)
            output.write('\n'.code)
            count++
        }
        return count > 0
    }

    internal fun encodeRecord(row: PodcastSnapshotFiles.BackupRow): ByteArray {
        if (!PodcastSnapshotFiles.validProfileId(row.profileId)) throw IOException("Invalid podcast profile")
        // Also enforce the standalone snapshot's bound, so every exported record can be restored.
        PodcastSnapshotCodec.encode(row.snapshot)
        return JsonWriter.string().`object`()
            .value("version", 1)
            .value("profileId", row.profileId)
            .value("snapshot", PodcastSnapshotCodec.toJson(row.snapshot))
            .end().done().toByteArray(Charsets.UTF_8).also {
                if (it.size > MAX_RECORD_BYTES) throw IOException("Podcast metadata record is too large")
            }
    }

    private fun decodeRecord(bytes: ByteArray): PodcastSnapshotFiles.BackupRow = try {
        val json = JsonParser.`object`().from(bytes.toString(Charsets.UTF_8))
        if (json.getInt("version") != 1) throw IOException("Unsupported podcast backup version")
        val profileId = json.getString("profileId") ?: throw IOException("Missing podcast profile")
        if (!PodcastSnapshotFiles.validProfileId(profileId)) throw IOException("Invalid podcast profile")
        val snapshot = PodcastSnapshotCodec.fromJson(json.getObject("snapshot") ?: throw IOException("Missing podcast snapshot"))
        PodcastSnapshotCodec.encode(snapshot)
        PodcastSnapshotFiles.BackupRow(profileId, snapshot)
    } catch (error: Exception) {
        throw IOException("Invalid podcast backup record", error)
    }

    /** A bounded byte reader avoids BufferedReader.readLine allocating an unbounded string. */
    internal fun readRecords(input: InputStream, limits: Limits = Limits(), consume: (PodcastSnapshotFiles.BackupRow) -> Unit) {
        val buffer = ByteArray(8192)
        val record = ByteArrayOutputStream()
        var count = 0
        var total = 0L
        fun append(offset: Int, length: Int) {
            if (record.size() + length > MAX_RECORD_BYTES) throw IOException("Podcast metadata record is too large")
            record.write(buffer, offset, length)
        }
        fun emit() {
            if (count >= limits.records) throw IOException("Too many podcast episodes in backup")
            consume(decodeRecord(record.toByteArray()))
            count++
            record.reset()
        }
        while (true) {
            val size = input.read(buffer)
            if (size < 0) break
            total += size
            if (total > limits.bytes) throw IOException("Podcast metadata backup is too large")
            var start = 0
            for (index in 0 until size) {
                if (buffer[index] == '\n'.code.toByte()) {
                    append(start, index - start)
                    emit()
                    start = index + 1
                }
            }
            append(start, size - start)
        }
        if (record.size() > 0) emit()
    }

    /** Missing optional entries in older backups stage an empty store, preserving legacy import. */
    @JvmStatic
    fun stage(context: Context, backup: StoredFileHelper): PodcastSnapshotFiles.RestorePlan = PodcastEpisodeStorage.files(context).stageRestore { consume ->
        ZipHelper.extractFileFromZip(backup, BackupFileLocator.FILE_NAME_PODCAST_EPISODES) { input -> readRecords(input, consume = consume) }
    }

    internal fun stage(files: PodcastSnapshotFiles, input: InputStream, limits: Limits = Limits()): PodcastSnapshotFiles.RestorePlan = files.stageRestore { consume -> readRecords(input, limits, consume) }
}
