/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonObject
import java.util.Locale
import org.schabi.newpipe.extractor.stream.StreamType

/** Reads provider status/duration metadata, never video titles or a guessed start-time cutoff. */
object YoutubeUpcomingMetadata {
    private val durationText = Regex("\\d+(?::[0-5]\\d){1,3}")
    private val liveBadgeStyles = setOf(
        "THUMBNAIL_OVERLAY_BADGE_STYLE_LIVE",
        "BADGE_STYLE_TYPE_LIVE_NOW",
        "BADGE_STYLE_TYPE_LIVE"
    )
    private val startedStreamTypes = setOf(
        StreamType.LIVE_STREAM,
        StreamType.AUDIO_LIVE_STREAM,
        StreamType.POST_LIVE_STREAM,
        StreamType.POST_LIVE_AUDIO_STREAM
    )

    private val schedulePrefixes = listOf(
        "scheduled for", "scheduled to start", "premieres", "premiere on",
        "starts at", "starts on", "starts in", "live in",
        "трансляция запланирована на", "начало трансляции", "премьера",
        "запланировано на", "трансляция начнётся", "трансляция начнется",
        "планируемая дата публикации"
    )

    // YoutubeService requests Zulu to preserve original titles. Its date follows
    // the prefix directly with a hyphen, unlike the English and Russian labels.
    private const val ZULU_DATE_PREFIX = "kuhlelelwe umhlaka-"
    private val upcomingLabels = setOf(
        "okuseza",
        "upcoming",
        "upcoming livestream",
        "upcoming live stream",
        "scheduled",
        "предстоящая трансляция",
        "запланировано"
    )

    @JvmStatic
    fun status(video: JsonObject, streamType: StreamType): Boolean? {
        if (streamType in startedStreamTypes) return false

        val timeOverlays = video.getArray("thumbnailOverlays").filterIsInstance<JsonObject>()
            .map { it.getObject("thumbnailOverlayTimeStatusRenderer") }
        val legacyBadges = video.getArray("badges").filterIsInstance<JsonObject>()
            .map { it.getObject("metadataBadgeRenderer") }
        val badges = thumbnailBadges(video)
        if (timeOverlays.any { it.getString("style", "").equals("LIVE", ignoreCase = true) } ||
            badges.any { it.getString("badgeStyle", "") in liveBadgeStyles } ||
            legacyBadges.any { it.getString("style", "") in liveBadgeStyles || it.getString("label", "").equals("LIVE NOW", ignoreCase = true) }
        ) {
            return false
        }
        if (video["upcomingEventData"] is JsonObject ||
            timeOverlays.any { it.getString("style", "").equals("UPCOMING", ignoreCase = true) } ||
            badges.any { it.getString("badgeStyle", "") == "THUMBNAIL_OVERLAY_BADGE_STYLE_UPCOMING" }
        ) {
            return true
        }
        val labels = timeOverlays.map { text(it.getObject("text")) } +
            badges.map { it.getString("text", "") } + legacyBadges.map { it.getString("label", "") }
        if (labels.any(::isScheduleLabel) || schedulingTexts(video).any(::isScheduleLabel)) return true

        val durations = listOf(text(video.getObject("lengthText"))) + labels
        if (durations.any { durationText.matches(it.trim()) }) return false

        // Sparse endpoints, including RSS, must not erase an earlier explicit provider state.
        return null
    }

    internal fun isScheduleLabel(value: String): Boolean {
        val normalized = value.trim().lowercase(Locale.ROOT)
        if (normalized.startsWith(ZULU_DATE_PREFIX) && normalized.getOrNull(ZULU_DATE_PREFIX.length)?.isDigit() == true) {
            return true
        }
        return normalized in upcomingLabels || schedulePrefixes.any { prefix ->
            normalized == prefix || normalized.startsWith("$prefix ") || normalized.startsWith("$prefix:")
        }
    }

    internal fun stripSchedulePrefix(value: String): String {
        val normalized = value.lowercase(Locale.ROOT)
        if (normalized.startsWith(ZULU_DATE_PREFIX)) return value.substring(ZULU_DATE_PREFIX.length).trimStart()
        val prefix = schedulePrefixes.firstOrNull { normalized.startsWith("$it ") || normalized.startsWith("$it:") }
        return if (prefix == null) value else value.substring(prefix.length).trimStart(' ', ':')
    }

    /** Read only card metadata fields, not arbitrary titles or commands. */
    internal fun schedulingTexts(video: JsonObject): List<String> = buildList {
        add(text(video.getObject("publishedTimeText")))
        add(text(video.getObject("upcomingEventData").getObject("upcomingEventText")))
        // The thumbnail label may be the only location of the provider's full start time.
        // Include only explicit schedule labels or text owned by a structured Upcoming badge.
        for (overlay in video.getArray("thumbnailOverlays").filterIsInstance<JsonObject>().take(16)) {
            val renderer = overlay.getObject("thumbnailOverlayTimeStatusRenderer")
            val label = text(renderer.getObject("text"))
            if (renderer.getString("style", "").equals("UPCOMING", ignoreCase = true) || isScheduleLabel(label)) {
                add(label)
                renderer.getString("accessibilityLabel")?.let(::add)
                renderer.getObject("text").getObject("accessibility").getObject("accessibilityData")
                    .getString("label")?.let(::add)
            }
        }
        for (badge in thumbnailBadges(video).take(16)) {
            val label = badge.getString("text", "")
            val accessible = badge.getString("accessibilityLabel", "")
            if (badge.getString("badgeStyle", "") == "THUMBNAIL_OVERLAY_BADGE_STYLE_UPCOMING" ||
                isScheduleLabel(label) || isScheduleLabel(accessible)
            ) {
                add(label)
                add(accessible)
            }
        }
        val rows = video.getObject("metadata").getObject("lockupMetadataViewModel")
            .getObject("metadata").getObject("contentMetadataViewModel").getArray("metadataRows")
        for (row in rows.filterIsInstance<JsonObject>().take(8)) {
            for (part in row.getArray("metadataParts").filterIsInstance<JsonObject>().take(16)) {
                val partText = part.getObject("text")
                partText.getString("content")?.let(::add)
                partText.getString("accessibilityLabel")?.let(::add)
                partText.getObject("accessibility").getObject("accessibilityData").getString("label")?.let(::add)
                part.getString("accessibilityLabel")?.let(::add)
            }
        }
    }.filter { it.isNotBlank() && it.length <= 512 }

    private fun thumbnailBadges(video: JsonObject): List<JsonObject> = video.getObject("contentImage")
        .getObject("thumbnailViewModel").getArray("overlays").filterIsInstance<JsonObject>().flatMap { overlay ->
            overlay.getObject("thumbnailBottomOverlayViewModel").getArray("badges") +
                overlay.getObject("thumbnailOverlayBadgeViewModel").getArray("thumbnailBadges")
        }.filterIsInstance<JsonObject>().map { it.getObject("thumbnailBadgeViewModel") }

    private fun text(value: JsonObject): String = value.getString("simpleText")
        ?: value.getArray("runs").filterIsInstance<JsonObject>().joinToString("") { it.getString("text", "") }
}
