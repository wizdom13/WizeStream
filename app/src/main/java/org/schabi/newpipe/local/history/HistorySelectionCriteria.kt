/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import java.time.OffsetDateTime
import java.util.Locale
import org.schabi.newpipe.database.history.model.HistoryIndexRow
import org.schabi.newpipe.database.stream.StreamStatisticsEntry
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.util.StreamFilterSelection

/** One selection predicate for the existing display and the indexed reader. */
class HistorySelectionCriteria @JvmOverloads constructor(
    selectedStreamFilters: String,
    contextualSearchQuery: String,
    internal val dateFrom: Long,
    internal val dateTo: Long,
    private val radioOnly: Boolean = false
) {
    private val selection = StreamFilterSelection.parse(selectedStreamFilters)
    private val query = contextualSearchQuery.lowercase(Locale.ROOT)

    internal fun isDateOnly(): Boolean = !radioOnly && !selection.isActive && query.isEmpty()

    fun isUnfiltered(): Boolean = isDateOnly() &&
        dateFrom == Long.MIN_VALUE && dateTo == Long.MAX_VALUE

    private fun matchesTextAndDate(title: String, uploader: String, date: OffsetDateTime): Boolean = HistoryViewOptions.inDateRange(date.toLocalDate(), dateFrom, dateTo) &&
        (query.isEmpty() || title.lowercase(Locale.ROOT).contains(query) || uploader.lowercase(Locale.ROOT).contains(query))

    fun matches(entry: StreamStatisticsEntry): Boolean = (!radioOnly || entry.streamEntity.serviceId == PlayQueueItem.RADIO_SERVICE_ID) && matchesTextAndDate(
        entry.streamEntity.title,
        entry.streamEntity.uploader,
        entry.latestAccessDate
    ) && selection.matches(entry)

    internal fun matches(row: HistoryIndexRow): Boolean = (!radioOnly || row.serviceId == PlayQueueItem.RADIO_SERVICE_ID) && matchesTextAndDate(
        row.title,
        row.uploader,
        row.latestAccessDate
    ) && selection.matchesHistoryMetadata(
        row.serviceId,
        row.url,
        row.title,
        row.streamType,
        row.duration,
        row.uploadDate,
        row.shortFormContent,
        row.upcomingStatus,
        row.contentCategory,
        row.streamId,
        row.progressMillis
    )
}
