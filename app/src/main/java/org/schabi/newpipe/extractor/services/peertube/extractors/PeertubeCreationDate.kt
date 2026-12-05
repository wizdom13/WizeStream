/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.peertube.extractors

import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.format.DateTimeParseException

/** Display only the explicit creation month of the requested PeerTube actor. */
object PeertubeCreationDate {
    @JvmStatic
    fun month(timestamp: String?): String? {
        val value = timestamp?.takeIf { it.length in 20..40 } ?: return null
        return try {
            val date = OffsetDateTime.parse(value)
            if (date.year in 1..9999) YearMonth.from(date).toString() else null
        } catch (_: DateTimeParseException) {
            null
        }
    }
}
