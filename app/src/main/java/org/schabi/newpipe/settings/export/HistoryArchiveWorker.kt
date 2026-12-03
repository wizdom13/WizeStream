/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import android.content.Context
import android.net.Uri
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.sync.RoomHistorySyncStore

class HistoryArchiveWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        val staging = HistoryImportStaging(applicationContext)
        var createdPreview: String? = null
        var consumedPreview: String? = null
        return try {
            val profileId = requireNotNull(inputData.getString("profile"))
            fun checkAvailable() {
                if (isStopped || Thread.currentThread().isInterrupted) throw HistoryTransferCancelledException()
                if (ProfileManager.getProfile(applicationContext, profileId) == null) throw HistoryTransferProfileException()
            }
            checkAvailable()
            val database = NewPipeDatabase.getInstance(applicationContext)
            val history by lazy { RoomHistorySyncStore.get(applicationContext, database) }
            val store = HistoryArchiveStore(
                database,
                profileId,
                { id, time, count -> history.recordWatchEvent(profileId, id, time, count) },
                { service, query, time -> history.recordSearch(profileId, service, query, time) },
                ::checkAvailable
            )
            val action = requireNotNull(inputData.getString("action"))
            if (action == "import") {
                val token = requireNotNull(inputData.getString("preview"))
                val staged = staging.load(token, profileId)
                consumedPreview = token
                val count = store.applyPreview(staged.archive, staged.filter, staged.preview, inputData.getBoolean("omitConflicts", false))
                Result.success(workDataOf("count" to count))
            } else {
                val uri = Uri.parse(requireNotNull(inputData.getString("uri")))
                val filter = inputData.getString("filter")?.let(HistoryTransferFilter::decode) ?: HistoryTransferFilter()
                val resolver = applicationContext.contentResolver
                if (action == "preview") {
                    val archive = requireNotNull(resolver.openInputStream(uri)).use(HistoryArchiveCodec::decode)
                    val preview = store.preview(archive, filter)
                    checkAvailable()
                    val token = staging.save(StagedHistoryImport(profileId, archive, filter, preview, System.currentTimeMillis()))
                    createdPreview = token
                    checkAvailable()
                    val profile = requireNotNull(ProfileManager.getProfile(applicationContext, profileId))
                    Result.success(
                        workDataOf(
                            "preview" to token,
                            "profile" to profileId,
                            "profileName" to ProfileManager.getDisplayName(applicationContext, profile),
                            "new" to preview.newCount,
                            "duplicates" to preview.duplicateCount,
                            "conflicts" to preview.conflictingCount,
                            "excluded" to preview.excludedCount,
                            "unknown" to preview.unknownCategoryCount,
                            "addable" to preview.addableCount,
                            "withoutConflicts" to preview.withoutConflictsCount
                        )
                    )
                } else {
                    require(action == "json" || action == "csv")
                    val archive = store.export(filter)
                    val text = if (action == "json") HistoryArchiveCodec.encode(archive) else HistoryArchiveCodec.csv(archive)
                    val bytes = text.toByteArray(Charsets.UTF_8)
                    require(bytes.size <= HistoryArchiveCodec.MAX_BYTES) { "History export exceeds 32 MiB" }
                    checkAvailable()
                    requireNotNull(resolver.openOutputStream(uri, "wt")).use { output ->
                        var offset = 0
                        while (offset < bytes.size) {
                            checkAvailable()
                            val count = minOf(8192, bytes.size - offset)
                            output.write(bytes, offset, count)
                            offset += count
                        }
                    }
                    Result.success(workDataOf("count" to archive.watches.size + archive.searches.size))
                }
            }
        } catch (error: Exception) {
            createdPreview?.let { runCatching { staging.delete(it) } }
            // Parser/provider errors can embed private queries or URLs. Show a safe explanation.
            val explanation = when (error) {
                is HistoryPreviewChangedException -> error.message
                is HistoryTransferCancelledException -> "History operation cancelled"
                is HistoryTransferProfileException -> "The selected profile no longer exists"
                else -> "Could not process history. Check the file, selected filters and file access, then try again."
            }
            Result.failure(workDataOf("error" to explanation))
        } finally {
            consumedPreview?.let { runCatching { staging.delete(it) } }
        }
    }
}

private class HistoryTransferCancelledException : IllegalStateException()
private class HistoryTransferProfileException : IllegalStateException()
