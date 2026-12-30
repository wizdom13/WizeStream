/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.time.format.ResolverStyle
import java.util.Locale
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.StreamType

/** Scheduled provider metadata only; YouTube requests use utcOffsetMinutes=0. */
object YoutubeScheduledTime {
    data class Scheduled(val date: DateWrapper, val text: String)

    private val numericDate = Regex(
        """(?<![\d/.-])(\d{1,4})([/.-])(\d{1,2})\2(\d{2,4})(?:,\s*|\s+at\s+|\s+)(\d{1,2}):(\d{2})(?:\s*([aApP])\.?[mM]\.?)?(?:\s*(?:UTC|GMT|Z))?\s*$"""
    )
    private val startedTypes = setOf(
        StreamType.LIVE_STREAM,
        StreamType.AUDIO_LIVE_STREAM,
        StreamType.POST_LIVE_STREAM,
        StreamType.POST_LIVE_AUDIO_STREAM
    )

    @JvmStatic
    fun read(video: JsonObject, type: StreamType, localization: Localization?): Scheduled? {
        if (type in startedTypes || YoutubeUpcomingMetadata.status(video, type) != true) return null
        epoch(video.getObject("upcomingEventData")["startTime"])?.let {
            return Scheduled(DateWrapper(it), it.toString())
        }
        val metadata = YoutubeUpcomingMetadata.schedulingTexts(video)
        for (text in metadata) {
            parse(text, localization)?.let { return Scheduled(DateWrapper(it), text.trim()) }
        }
        // Some compact premiere cards split the calendar date and clock across parts.
        for ((date, clock) in metadata.zipWithNext()) {
            if (!YoutubeUpcomingMetadata.isScheduleLabel(date) || ':' !in clock) continue
            val combined = "$date, $clock"
            parse(combined, localization)?.let { return Scheduled(DateWrapper(it), combined) }
        }
        return null
    }

    internal fun epoch(value: Any?): OffsetDateTime? {
        val raw = value?.toString()?.takeIf { it.length <= 16 }?.toLongOrNull() ?: return null
        val millis = if (raw in 1..9_999_999_999L) raw * 1000 else raw
        if (millis !in 1..253_402_300_799_999L) return null
        return runCatching { Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC) }.getOrNull()
    }

    internal fun parse(value: String?, localization: Localization?): OffsetDateTime? {
        if (value.isNullOrBlank() || value.length > 512) return null
        val text = value.map { char ->
            Character.digit(char, 10).takeIf { it >= 0 }?.let { '0' + it } ?: char
        }.joinToString("").replace(Regex("[\\p{Z}\\s]+"), " ").trim()
        runCatching { OffsetDateTime.parse(text) }.getOrNull()?.let { return it }
        val match = numericDate.find(YoutubeUpcomingMetadata.stripSchedulePrefix(text)) ?: return parseNamedDate(text, localization)
        val first = match.groupValues[1].toIntOrNull() ?: return null
        val second = match.groupValues[3].toIntOrNull() ?: return null
        val last = match.groupValues[4].toIntOrNull() ?: return null
        val year: Int
        val month: Int
        val day: Int
        if (match.groupValues[1].length == 4) {
            year = first
            month = second
            day = last
        } else {
            year = if (match.groupValues[4].length == 2) 2000 + last else last
            val monthFirst = when {
                first > 12 && second in 1..12 -> false
                second > 12 && first in 1..12 -> true
                else -> monthFirst(localization) ?: return null
            }
            month = if (monthFirst) first else second
            day = if (monthFirst) second else first
        }
        if (year !in 1970..9999) return null
        var hour = match.groupValues[5].toIntOrNull() ?: return null
        val minute = match.groupValues[6].toIntOrNull() ?: return null
        val meridiem = match.groupValues[7]
        if (meridiem.isNotEmpty()) {
            if (hour !in 1..12) return null
            hour = hour % 12 + if (meridiem.equals("p", ignoreCase = true)) 12 else 0
        }
        return runCatching { LocalDateTime.of(year, month, day, hour, minute).atOffset(ZoneOffset.UTC) }.getOrNull()
    }

    private fun parseNamedDate(text: String, localization: Localization?): OffsetDateTime? {
        val date = YoutubeUpcomingMetadata.stripSchedulePrefix(text)
            .replace(" at ", ", ", ignoreCase = true)
        // Only try explicit full calendar date/clock patterns, never relative labels.
        if (date.none(Char::isLetter) || date.count { it.isDigit() } < 7 || ':' !in date) return null
        val locales = listOfNotNull(localization?.asLocale(), Locale.ENGLISH).distinct()
        val patterns = listOf("MMM d, uuuu, h:mm a", "MMM d, uuuu, H:mm", "MMMM d, uuuu, h:mm a", "MMMM d, uuuu, H:mm", "d MMM uuuu, H:mm", "d MMMM uuuu H:mm", "d MMMM uuuu, H:mm", "d MMM uuuu, h:mm a", "d MMMM uuuu, h:mm a")
        for (locale in locales) {
            for (pattern in patterns) {
                val parsed = runCatching {
                    val formatter = DateTimeFormatterBuilder().parseCaseInsensitive()
                        .appendPattern(pattern).toFormatter(locale).withResolverStyle(ResolverStyle.STRICT)
                    LocalDateTime.parse(date, formatter).atOffset(ZoneOffset.UTC)
                }.getOrNull()
                if (parsed != null && parsed.year in 1970..9999) return parsed
            }
        }
        return null
    }

    private fun monthFirst(localization: Localization?): Boolean? {
        if (localization == null || localization.countryCode.isBlank()) return null
        val pattern = runCatching {
            DateTimeFormatterBuilder.getLocalizedDateTimePattern(
                FormatStyle.SHORT,
                null,
                IsoChronology.INSTANCE,
                localization.asLocale()
            )
        }.getOrNull() ?: return null
        val month = pattern.indexOfFirst { it == 'M' || it == 'L' }
        val day = pattern.indexOf('d')
        return if (month >= 0 && day >= 0) month < day else null
    }
}
