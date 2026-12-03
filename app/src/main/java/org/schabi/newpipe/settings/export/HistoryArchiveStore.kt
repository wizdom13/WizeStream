/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.Callable
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.history.model.SearchHistoryEntry
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

@Serializable
internal data class HistoryImportPreview(
    val newCount: Int,
    val duplicateCount: Int,
    val conflictingCount: Int,
    val excludedCount: Int,
    val unknownCategoryCount: Int,
    val addableCount: Int,
    val withoutConflictsCount: Int,
    val fingerprint: String
)

internal class HistoryPreviewChangedException : IllegalStateException("History changed after the preview. Choose the file again to review the current changes.")

internal class HistoryArchiveStore(
    private val database: AppDatabase,
    private val profileId: String,
    private val recordWatch: (Long, Long, Long) -> Unit = { _, _, _ -> },
    private val recordSearch: (Int, String, Long) -> Unit = { _, _, _ -> },
    private val checkAvailable: () -> Unit = {}
) {
    fun export(filter: HistoryTransferFilter = HistoryTransferFilter()): HistoryArchive = database.runInTransaction(
        Callable {
            checkpoint()
            filter.apply(snapshot()).also { checkpoint() }
        }
    )

    fun preview(archive: HistoryArchive, filter: HistoryTransferFilter = HistoryTransferFilter()): HistoryImportPreview = database.runInTransaction(
        Callable { evaluate(archive, filter).preview }
    )

    /** Re-evaluate under the same write transaction; never apply a stale confirmation. */
    fun applyPreview(
        archive: HistoryArchive,
        filter: HistoryTransferFilter,
        preview: HistoryImportPreview,
        omitConflicts: Boolean
    ): Int = database.runInTransaction(
        Callable {
            val review = evaluate(archive, filter)
            if (review.preview != preview) throw HistoryPreviewChangedException()
            apply(review, omitConflicts)
        }
    )

    /** Compatibility entry point: preserve existing events and metadata, adding missing events. */
    fun merge(archive: HistoryArchive): Int = database.runInTransaction(
        Callable { apply(evaluate(archive, HistoryTransferFilter()), omitConflicts = false) }
    )

    private fun snapshot(): HistoryArchive = HistoryArchive(
        watches = database.streamHistoryDAO().getAllDirectForProfile(profileId).map { event ->
            checkpoint()
            val stream = requireNotNull(database.streamDAO().getStreamDirect(event.streamUid))
            stream.archive(event.accessDate.toInstant().toEpochMilli(), event.repeatCount)
        },
        searches = database.searchHistoryDAO().getAllDirectForProfile(profileId).mapNotNull { event ->
            checkpoint()
            val date = event.creationDate ?: return@mapNotNull null
            val query = event.search ?: return@mapNotNull null
            ArchivedSearch(event.serviceId, query, date.toInstant().toEpochMilli())
        }
    )

    private fun evaluate(archive: HistoryArchive, filter: HistoryTransferFilter): Review {
        checkpoint()
        HistoryArchiveCodec.validate(archive)
        filter.validate()
        val selected = filter.apply(archive)
        val current = snapshot()
        val journal = HistoryArchiveJournal.activeWatchCounts(database, profileId, selected.watches, ::checkpoint)
        val watchCounts = mutableMapOf<HistoryWatchKey, MutableSet<Long>>()
        current.watches.forEach { watchCounts.getOrPut(it.key()) { mutableSetOf() }.add(it.repeatCount) }
        // A sync materialization can replace several dates with a single latest-date row.
        // The original active journal entries prevent those dates being imported again.
        journal.counts.forEach { (key, counts) -> watchCounts.getOrPut(key) { mutableSetOf() }.addAll(counts) }
        val searches = current.searches.map { it.copy(query = it.query.trim()) }.toMutableSet()
        val streams = mutableMapOf<Pair<Int, String>, StreamEntity>()
        val digest = MessageDigest.getInstance("SHA-256")
        fun fingerprint(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            digest.update(bytes.size.toString().toByteArray(Charsets.US_ASCII))
            digest.update(0.toByte())
            digest.update(bytes)
        }
        fingerprint(profileId)
        fingerprint("${archive.format}:${archive.version}")
        archive.watches.forEach { fingerprint(Json.encodeToString(it)) }
        archive.searches.forEach { fingerprint(Json.encodeToString(it)) }
        fingerprint(filter.copy(sourceTypes = filter.sourceTypes.sorted().toSet(), categories = filter.categories.sorted().toSet()).encode())
        current.watches.forEach { fingerprint(Json.encodeToString(it)) }
        current.searches.forEach { fingerprint(Json.encodeToString(it)) }
        fingerprint(journal.fingerprint)
        var newCount = 0
        var duplicates = 0
        var conflicts = 0
        val candidates = mutableListOf<WatchCandidate>()
        selected.watches.groupBy { it.key() }.forEach { (key, events) ->
            checkpoint()
            val event = events.first()
            val identity = event.serviceId to event.url
            val stream = streams[identity] ?: database.streamDAO().getStreamDirect(event.serviceId, event.url)?.also { existing ->
                streams[identity] = existing
                fingerprint(Json.encodeToString(existing.archive(0, 0)))
            }
            val counts = watchCounts[key]
            val internalConflict = events.any { it != event }
            val conflict = internalConflict || (stream != null && !stream.matchesMetadata(event)) || (counts != null && event.repeatCount !in counts)
            when {
                conflict -> {
                    conflicts += if (internalConflict) events.size else 1
                    if (!internalConflict) duplicates += events.size - 1
                }

                counts != null -> duplicates += events.size

                else -> {
                    newCount++
                    duplicates += events.size - 1
                }
            }
            if (counts == null) candidates += WatchCandidate(event, conflict)
            if (stream == null) streams[identity] = event.entity()
        }
        val newSearches = mutableListOf<ArchivedSearch>()
        selected.searches.forEach { event ->
            checkpoint()
            if (searches.add(event.copy(query = event.query.trim()))) {
                newCount++
                newSearches += event
            } else {
                duplicates++
            }
        }
        checkpoint()
        return Review(
            preview = HistoryImportPreview(
                newCount,
                duplicates,
                conflicts,
                archive.watches.size + archive.searches.size - selected.watches.size - selected.searches.size,
                archive.watches.count { it.contentCategory == null && filter.matchesBeforeCategory(it) },
                candidates.size + newSearches.size,
                candidates.count { !it.conflict } + newSearches.size,
                digest.digest().joinToString("") { "%02x".format(it) }
            ),
            watches = candidates,
            searches = newSearches
        )
    }

    private fun apply(review: Review, omitConflicts: Boolean): Int {
        var added = 0
        review.watches.filterNot { omitConflicts && it.conflict }.forEach { candidate ->
            checkpoint()
            val event = candidate.event
            val streamId = database.streamDAO().getStreamDirect(event.serviceId, event.url)?.uid
                ?: database.streamDAO().insert(event.entity())
            recordWatch(streamId, event.timestamp, event.repeatCount)
            database.streamHistoryDAO().insert(
                StreamHistoryEntity(streamId, Instant.ofEpochMilli(event.timestamp).atOffset(ZoneOffset.UTC), event.repeatCount, profileId)
            )
            added++
        }
        review.searches.forEach { event ->
            checkpoint()
            recordSearch(event.serviceId, event.query, event.timestamp)
            database.searchHistoryDAO().insert(
                SearchHistoryEntry(Instant.ofEpochMilli(event.timestamp).atOffset(ZoneOffset.UTC), event.serviceId, event.query, profileId = profileId)
            )
            added++
        }
        // Cancellation or profile removal after the final row must roll back journal writes too.
        checkpoint()
        return added
    }

    private fun checkpoint() {
        check(!Thread.currentThread().isInterrupted) { "History operation cancelled" }
        checkAvailable()
    }

    private fun StreamEntity.archive(timestamp: Long, count: Long) = ArchivedWatch(
        serviceId, url, title, streamType.name, duration, uploader, timestamp, count,
        thumbnailUrl, sourceType, mimeType, contentCategory?.takeIf(HistoryTransferFilter.CATEGORIES::contains)
    )

    private fun ArchivedWatch.entity() = StreamEntity(
        serviceId = serviceId, url = url, title = title, streamType = StreamType.valueOf(streamType),
        duration = duration, uploader = uploader, thumbnailUrl = thumbnailUrl,
        sourceType = sourceType, mimeType = mimeType, contentCategory = contentCategory
    )

    private fun StreamEntity.matchesMetadata(event: ArchivedWatch): Boolean = title == event.title && streamType.name == event.streamType && duration == event.duration &&
        uploader == event.uploader && thumbnailUrl == event.thumbnailUrl &&
        sourceType == event.sourceType && mimeType == event.mimeType &&
        (event.contentCategory == null || event.contentCategory == contentCategory)

    private fun ArchivedWatch.key() = HistoryWatchKey(serviceId, url.trim(), timestamp)
    private data class WatchCandidate(val event: ArchivedWatch, val conflict: Boolean)
    private data class Review(val preview: HistoryImportPreview, val watches: List<WatchCandidate>, val searches: List<ArchivedSearch>)
}
