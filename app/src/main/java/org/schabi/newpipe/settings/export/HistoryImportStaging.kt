/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class StagedHistoryImport(
    val profileId: String,
    val archive: HistoryArchive,
    val filter: HistoryTransferFilter,
    val preview: HistoryImportPreview,
    val createdAtEpochMillis: Long
)

/** Private, bounded, expiring previews; confirmation never reopens a mutable provider URI. */
internal class HistoryImportStaging(context: Context, private val now: () -> Long = System::currentTimeMillis) {
    private val directory = File(context.cacheDir, "history-import-previews")

    fun save(value: StagedHistoryImport): String = synchronized(lock) {
        HistoryArchiveCodec.validate(value.archive)
        value.filter.validate()
        val bytes = Json.encodeToString(value).toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_STAGE_BYTES) { "History preview is too large" }
        check(directory.mkdirs() || directory.isDirectory) { "Unable to stage history preview" }
        prune()
        val token = UUID.randomUUID().toString()
        val atomic = AtomicFile(file(token))
        val output = atomic.startWrite()
        try {
            output.write(bytes)
            atomic.finishWrite(output)
        } catch (error: Throwable) {
            atomic.failWrite(output)
            throw error
        }
        token
    }

    fun load(token: String, profileId: String): StagedHistoryImport = synchronized(lock) {
        val input = AtomicFile(file(token)).openRead()
        val bytes = input.use {
            val result = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                require(result.size() + count <= MAX_STAGE_BYTES) { "History preview is too large" }
                result.write(buffer, 0, count)
            }
            result.toByteArray()
        }
        Json.decodeFromString<StagedHistoryImport>(bytes.toString(Charsets.UTF_8)).also {
            require(it.profileId == profileId) { "History preview belongs to another profile" }
            require(now() - it.createdAtEpochMillis in 0..MAX_AGE_MILLIS) { "History preview expired; choose the file again" }
            HistoryArchiveCodec.validate(it.archive)
            it.filter.validate()
        }
    }

    fun delete(token: String) = synchronized(lock) { AtomicFile(file(token)).delete() }

    private fun prune() {
        fun parts(base: File) = listOf(base, File("${base.path}.new"), File("${base.path}.bak"))
        val groups = directory.listFiles().orEmpty().mapNotNull { child ->
            val name = child.name.removeSuffix(".new").removeSuffix(".bak")
            val token = name.removeSuffix(".json")
            if (name.endsWith(".json") && runCatching { UUID.fromString(token).toString() == token }.getOrDefault(false)) File(directory, name) else null
        }.distinct()
        groups.forEach { base ->
            // No writer can hold this lock concurrently. A .new file is an interrupted write.
            File("${base.path}.new").delete()
            val modified = parts(base).filter(File::exists).maxOfOrNull(File::lastModified)
            if (modified != null && now() - modified > MAX_AGE_MILLIS) AtomicFile(base).delete()
        }
        val remaining = groups.filter { parts(it).any(File::exists) }
            .sortedBy { base -> parts(base).filter(File::exists).maxOf(File::lastModified) }
        remaining.dropLast(MAX_PREVIEWS - 1).forEach { AtomicFile(it).delete() }
        check(remaining.count { parts(it).any(File::exists) } < MAX_PREVIEWS) { "Too many history previews" }
    }

    private fun file(token: String): File {
        require(UUID.fromString(token).toString() == token) { "Invalid history preview" }
        return File(directory, "$token.json")
    }

    companion object {
        private val lock = Any()
        private const val MAX_STAGE_BYTES = HistoryArchiveCodec.MAX_BYTES + 16_384
        private const val MAX_PREVIEWS = 4
        internal const val MAX_AGE_MILLIS = 24 * 60 * 60 * 1000L
    }
}
