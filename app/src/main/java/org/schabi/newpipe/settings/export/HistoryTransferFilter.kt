/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Dates filter retained history/archive rows; Sync may already have combined older watch rows. */
@Serializable
internal data class HistoryTransferFilter(
    val watches: Boolean = true,
    val searches: Boolean = true,
    val fromEpochMillis: Long? = null,
    val untilEpochMillis: Long? = null,
    val serviceId: Int? = null,
    val sourceTypes: Set<String> = SOURCES,
    val categories: Set<String> = CATEGORIES,
    val includeUnknownCategory: Boolean = true
) {
    fun validate() {
        require(watches || searches) { "Select watch history or search history" }
        require(fromEpochMillis == null || fromEpochMillis in 0..253402300799999L) { "Invalid start date" }
        require(untilEpochMillis == null || untilEpochMillis in 1..253402300800000L) { "Invalid end date" }
        require(fromEpochMillis == null || untilEpochMillis == null || fromEpochMillis < untilEpochMillis) { "The end date must not precede the start date" }
        require(serviceId == null || serviceId >= -3) { "Invalid service" }
        require(SOURCES.containsAll(sourceTypes) && CATEGORIES.containsAll(categories)) { "Invalid history filters" }
    }

    private fun matchesCommon(service: Int, timestamp: Long): Boolean = (serviceId == null || serviceId == service) &&
        (fromEpochMillis == null || timestamp >= fromEpochMillis) &&
        (untilEpochMillis == null || timestamp < untilEpochMillis)

    fun matchesBeforeCategory(event: ArchivedWatch): Boolean = watches && matchesCommon(event.serviceId, event.timestamp) && event.sourceType in sourceTypes

    fun matches(event: ArchivedWatch): Boolean = matchesBeforeCategory(event) &&
        (event.contentCategory?.let(categories::contains) ?: includeUnknownCategory)

    // Search queries have neither a media source type nor a provider content category.
    fun matches(event: ArchivedSearch): Boolean = searches && matchesCommon(event.serviceId, event.timestamp)

    fun apply(archive: HistoryArchive): HistoryArchive {
        validate()
        return archive.copy(watches = archive.watches.filter(::matches), searches = archive.searches.filter(::matches))
    }

    fun encode(): String = Json.encodeToString(this)

    companion object {
        val SOURCES = setOf("REMOTE", "LOCAL", "RADIO", "LIVE_TV")
        val CATEGORIES = setOf("TRACKS", "PODCASTS", "COURSES")

        fun decode(value: String): HistoryTransferFilter {
            require(value.length <= 4096) { "History filters are too large" }
            return Json.decodeFromString<HistoryTransferFilter>(value).also { it.validate() }
        }

        fun dateBoundary(text: String, inclusiveEnd: Boolean = false): Long? {
            if (text.isBlank()) return null
            val date = LocalDate.parse(text.trim())
            require(date.year in 1970..9999) { "Invalid date" }
            return (if (inclusiveEnd) date.plusDays(1) else date).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        }
    }
}
