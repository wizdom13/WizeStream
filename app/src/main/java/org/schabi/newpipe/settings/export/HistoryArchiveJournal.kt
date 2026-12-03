/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import java.security.MessageDigest
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.sync.HistorySyncRecordEntity
import org.schabi.newpipe.sync.HistoryRecordCodec
import org.schabi.newpipe.sync.HistoryRecordId
import org.schabi.newpipe.sync.HistoryRecordType
import org.schabi.newpipe.sync.HistoryStreamIdentity
import org.schabi.newpipe.sync.HistorySyncCategory
import org.schabi.newpipe.sync.HistoryVersionStamp

internal data class HistoryWatchKey(val service: Int, val url: String, val timestamp: Long)
internal data class HistoryJournalMatches(val counts: Map<HistoryWatchKey, Set<Long>>, val fingerprint: String)

/** Read the original active events after Sync folds watch rows into a latest-date aggregate. */
internal object HistoryArchiveJournal {
    fun activeWatchCounts(
        database: AppDatabase,
        profileId: String,
        requested: List<ArchivedWatch>,
        checkpoint: () -> Unit
    ): HistoryJournalMatches {
        if (requested.isEmpty()) return HistoryJournalMatches(emptyMap(), "")
        val requestedCounts = requested.groupBy { HistoryWatchKey(it.serviceId, it.url.trim(), it.timestamp) }
            .mapValues { (_, events) -> events.map { it.repeatCount }.toSet() }
        val streamTombstones = requested.map {
            HistoryRecordId.watchStreamTombstone(profileId, HistoryStreamIdentity(it.serviceId, it.url.trim()))
        }.toSet()
        val globalId = HistoryRecordId.watchAllTombstone(profileId)
        val cutoffs = mutableMapOf<String, HistoryVersionStamp>()
        val digest = MessageDigest.getInstance("SHA-256")
        fun fingerprint(row: HistorySyncRecordEntity) {
            // IDs and versions bind the preview without copying private journal payloads.
            digest.update("${row.recordId}:${row.lamportVersion}:${row.originPeerId}:${row.originRevision}\n".toByteArray(Charsets.UTF_8))
        }
        fun eachPage(block: (HistorySyncRecordEntity) -> Unit) {
            var after = ""
            while (true) {
                checkpoint()
                val page = database.historySyncDAO().getRecordsForProfilePage(HistorySyncCategory.WATCH.name, profileId, after, 256)
                if (page.isEmpty()) return
                page.forEach(block)
                after = page.last().recordId
            }
        }
        // Resolve deletion cutoffs first, using bounded pages rather than loading an unbounded journal.
        eachPage { row ->
            if (row.recordId == globalId || row.recordId in streamTombstones) {
                cutoffs[row.recordId] = row.stamp
                fingerprint(row)
            }
        }
        val counts = mutableMapOf<HistoryWatchKey, MutableSet<Long>>()
        eachPage { row ->
            if (row.recordType != HistoryRecordType.WATCH_EVENT.name || row.isDeleted) return@eachPage
            if (cutoffs[globalId]?.let { row.stamp <= it } == true) return@eachPage
            val event = row.recordJson?.let(HistoryRecordCodec::decode)?.watchEvent ?: return@eachPage
            val key = HistoryWatchKey(event.stream.serviceId, event.stream.url.trim(), event.watchedAtEpochMillis)
            val wanted = requestedCounts[key] ?: return@eachPage
            val streamCutoff = cutoffs[HistoryRecordId.watchStreamTombstone(profileId, event.stream.identity)]
            if (streamCutoff != null && row.stamp <= streamCutoff) return@eachPage
            // Only requested counts plus one mismatch marker are needed; memory is bounded by the archive.
            counts.getOrPut(key) { mutableSetOf() }.add(if (event.repeatCount in wanted) event.repeatCount else Long.MIN_VALUE)
            fingerprint(row)
        }
        return HistoryJournalMatches(counts, digest.digest().joinToString("") { "%02x".format(it) })
    }

    private val HistorySyncRecordEntity.stamp: HistoryVersionStamp
        get() = HistoryVersionStamp(lamportVersion, originPeerId, originRevision)
}
