/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.localization.TimeAgoPatternsManager
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItemExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.feed.service.FeedFetchPolicy
import org.schabi.newpipe.local.feed.service.ScheduledLiveFeedSupplement
import org.schabi.newpipe.util.UpcomingStreamCountdown

class YoutubeScheduledTimeTest {
    private val british = Localization("en", "GB")
    private val american = Localization("en", "US")

    @Test
    fun capturedPremiereSuppliesTheSameScheduledInstantThroughBothExtractorRoutes() {
        for (item in collected(fixture(), british)) {
            assertEquals(true, item.upcomingStatus)
            assertEquals(OffsetDateTime.parse("2025-08-14T13:00:00Z"), item.uploadDate!!.offsetDateTime())
            assertEquals(false, item.uploadDate!!.isApproximation)
            assertEquals("Premieres 14/08/2025, 13:00", item.textualUploadDate)
        }
    }

    @Test
    fun ambiguousNumericDatesUseTheRequestCountryAndNeverTheDeviceLocale() {
        val text = "Premieres 03/12/2026, 13:00"
        assertEquals(OffsetDateTime.parse("2026-12-03T13:00:00Z"), YoutubeScheduledTime.parse(text, british))
        assertEquals(OffsetDateTime.parse("2026-03-12T13:00:00Z"), YoutubeScheduledTime.parse(text, american))
        assertNull(YoutubeScheduledTime.parse(text, null))
        assertNull(YoutubeScheduledTime.parse(text, Localization("en")))
    }

    @Test
    fun supportsProviderNumericSeparatorsYearWidthsAndTwelveHourTime() {
        val expected = OffsetDateTime.parse("2026-12-14T13:05:00Z")
        for ((text, locale) in listOf(
            "Premieres 14/12/2026, 13:05" to british,
            "Premieres 12/14/26, 1:05 PM" to american,
            "Premieres 14.12.2026 13:05" to Localization("ru", "RU"),
            "Premieres 2026-12-14 13:05 UTC" to null,
            "Premieres ١٤/١٢/٢٠٢٦,\u00a0١٣:٠٥" to null
        )) {
            assertEquals(text, expected, YoutubeScheduledTime.parse(text, locale))
        }
        assertEquals(0, YoutubeScheduledTime.parse("12/14/26, 12:00 AM", american)!!.hour)
        assertEquals(12, YoutubeScheduledTime.parse("12/14/26, 12:00 PM", american)!!.hour)
    }

    @Test
    fun malformedCalendarTimesAndUnknownOffsetsStayUnknown() {
        for (text in listOf(
            "Premieres 31/02/2026, 13:00",
            "Premieres 14/12/2026, 24:00",
            "Premieres 14/12/2026, 13:60",
            "Premieres 12/14/26, 13:00 PM",
            "Premieres 14/12/2026, 13:00 PST",
            "14/12/2026",
            "56 waiting",
            "Tomorrow",
            "x".repeat(513)
        )) {
            assertNull(text, YoutubeScheduledTime.parse(text, british))
        }
    }

    @Test
    fun structuredEpochSecondsOrMillisWinOverText() {
        val instant = OffsetDateTime.parse("2026-12-14T13:05:00Z").toInstant()
        for (epoch in listOf(instant.epochSecond, instant.toEpochMilli())) {
            val card = fixture().apply { put("upcomingEventData", JsonObject().apply { put("startTime", epoch.toString()) }) }
            for (item in collected(card, british)) assertEquals(instant, item.uploadDate!!.offsetDateTime().toInstant())
        }
        for (value in listOf(null, "", "invalid", "-1", "0", Long.MAX_VALUE.toString())) {
            assertNull(YoutubeScheduledTime.epoch(value))
        }
    }

    @Test
    fun unparseableUpcomingMetadataDoesNotFallBackToAnAssumedAmericanDate() {
        val card = fixture()
        schedulePart(card).getObject("text")["content"] = "Premieres 03/04/26 13:00"
        for (item in collected(card, null)) {
            assertEquals(true, item.upcomingStatus)
            assertNull(item.uploadDate)
        }
    }

    @Test
    fun accessibleSchedulingMetadataCanSupplyTheDateWithoutReadingTheTitle() {
        val card = fixture()
        schedulePart(card).getObject("text")["content"] = "Scheduled"
        schedulePart(card)["accessibilityLabel"] = "Premieres 14/12/2026, 13:05"
        for (item in collected(card, british)) {
            assertEquals(OffsetDateTime.parse("2026-12-14T13:05:00Z"), item.uploadDate!!.offsetDateTime())
        }
        schedulePart(card).remove("accessibilityLabel")
        card.getObject("metadata").getObject("lockupMetadataViewModel").getObject("title")["content"] = "Premieres 14/12/2026, 13:05"
        for (item in collected(card, british)) assertNull(item.uploadDate)
    }

    @Test
    fun explicitScheduleMetadataWorksWithoutEnglishThumbnailBadge() {
        val card = fixture()
        val badge = card.getObject("contentImage").getObject("thumbnailViewModel")
            .getArray("overlays").getObject(0).getObject("thumbnailOverlayBadgeViewModel")
            .getArray("thumbnailBadges").getObject(0).getObject("thumbnailBadgeViewModel")
        badge["text"] = "provider-localized label"
        val expected = OffsetDateTime.parse("2026-12-14T13:05:00Z")
        for ((label, locale) in listOf(
            "Scheduled for Dec 14, 2026, 1:05 PM" to american,
            "Трансляция запланирована на 14.12.2026, 13:05" to Localization("ru", "RU")
        )) {
            schedulePart(card).getObject("text")["content"] = label
            for (item in collected(card, locale)) {
                assertEquals(true, item.upcomingStatus)
                assertEquals(expected, item.uploadDate!!.offsetDateTime())
            }
        }
        schedulePart(card).getObject("text")["content"] = "Starts in 2 hours"
        for (item in collected(card, british)) {
            assertEquals(true, item.upcomingStatus)
            assertNull(item.uploadDate)
        }
    }

    @Test
    fun legacyScheduledTextSuppliesExactDateWithoutPublicationFallback() {
        val renderer = JsonParser.`object`().from("""{"videoId":"abcdefghijk","title":{"simpleText":"Broadcast"},"publishedTimeText":{"simpleText":"Scheduled for Dec 14, 2026, 1:05 PM"}}""")
        val parser = TimeAgoPatternsManager.getTimeAgoParserFor(american)
        val extractor = YoutubeStreamInfoItemExtractor(renderer, parser)
        assertEquals(true, extractor.upcomingStatus)
        assertEquals(OffsetDateTime.parse("2026-12-14T13:05:00Z"), extractor.uploadDate!!.offsetDateTime())
        renderer.getObject("publishedTimeText")["simpleText"] = "Starts in 2 hours"
        assertNull(extractor.uploadDate)
    }

    @Test
    fun startedStreamTypesDoNotReviveAStaleScheduledDate() {
        for (type in listOf(StreamType.LIVE_STREAM, StreamType.AUDIO_LIVE_STREAM, StreamType.POST_LIVE_STREAM, StreamType.POST_LIVE_AUDIO_STREAM)) {
            assertNull(YoutubeScheduledTime.read(fixture(), type, british))
        }
    }

    @Test
    fun modernUpcomingBadgeCanSupplyTheOnlyExactSchedule() {
        val card = fixture()
        schedulePart(card).getObject("text")["content"] = "Starts in 2 hours"
        val badge = card.getObject("contentImage").getObject("thumbnailViewModel")
            .getArray("overlays").getObject(0).getObject("thumbnailOverlayBadgeViewModel")
            .getArray("thumbnailBadges").getObject(0).getObject("thumbnailBadgeViewModel")
        badge["badgeStyle"] = "THUMBNAIL_OVERLAY_BADGE_STYLE_UPCOMING"
        badge["text"] = "Upcoming"
        badge["accessibilityLabel"] = "Premieres 14/12/2026, 13:05"
        val expected = OffsetDateTime.parse("2026-12-14T13:05:00Z")
        for (item in collected(card, british)) {
            assertEquals(true, item.upcomingStatus)
            assertEquals(expected, item.uploadDate!!.offsetDateTime())
        }
        badge.remove("accessibilityLabel")
        for (item in collected(card, british)) assertNull(item.uploadDate)
    }

    @Test
    fun legacyUpcomingOverlaySuppliesItsAccessibleScheduleButLiveStateWins() {
        val renderer = JsonParser.`object`().from(
            """{"videoId":"abcdefghijk","title":{"simpleText":"Broadcast"},"thumbnailOverlays":[{"thumbnailOverlayTimeStatusRenderer":{"style":"UPCOMING","text":{"simpleText":"Upcoming","accessibility":{"accessibilityData":{"label":"Scheduled for 14/12/2026, 13:05"}}}}}]}"""
        )
        val extractor = YoutubeStreamInfoItemExtractor(renderer, TimeAgoPatternsManager.getTimeAgoParserFor(british))
        assertEquals(true, extractor.upcomingStatus)
        assertEquals(OffsetDateTime.parse("2026-12-14T13:05:00Z"), extractor.uploadDate!!.offsetDateTime())
        val overlay = renderer.getArray("thumbnailOverlays").getObject(0).getObject("thumbnailOverlayTimeStatusRenderer")
        overlay["style"] = "LIVE"
        assertNull(YoutubeScheduledTime.read(renderer, StreamType.LIVE_STREAM, british))
    }

    @Test
    fun channelRefreshParsesNamedScheduleWithAnExplicitClock() {
        val card = fixture()
        schedulePart(card).getObject("text")["content"] = "Scheduled for December 14, 2026 at 1:05 PM"
        for (item in collected(card, american)) {
            assertEquals(true, item.upcomingStatus)
            assertEquals(OffsetDateTime.parse("2026-12-14T13:05:00Z"), item.uploadDate!!.offsetDateTime())
        }
        assertNull(YoutubeScheduledTime.parse("Scheduled for December 14, 2026 at 1:05 PM PST", american))
    }

    @Test
    fun nestedAccessibleScheduleSuppliesAnExactStartForAWaitingCard() {
        val card = fixture()
        val part = schedulePart(card).getObject("text")
        part["content"] = "Waiting"
        part["accessibilityLabel"] = "Scheduled for 18 December 2026 at 5:30 PM"
        for (item in collected(card, british)) {
            assertEquals(true, item.upcomingStatus)
            assertEquals(OffsetDateTime.parse("2026-12-18T17:30:00Z").toInstant(), item.uploadDate!!.offsetDateTime().toInstant())
        }
    }

    @Test
    fun productionChannelLocaleSuppliesBothFeedPathsAndCountdown() {
        val card = javaClass.getResourceAsStream("/youtube/scheduled-streams/zulu-live-lockup.json")!!.use {
            JsonParser.`object`().from(it)
        }
        val start = OffsetDateTime.parse("2026-12-25T12:05:00Z")
        val now = start.minusHours(1)
        for (item in collected(card, Localization("zu"))) {
            assertEquals(true, item.upcomingStatus)
            assertEquals(start, item.uploadDate!!.offsetDateTime())
            assertEquals(true, FeedFetchPolicy(now = now).isLiveOrUpcoming(item))
            val supplemented = ScheduledLiveFeedSupplement.merge(emptyList(), listOf(item)).single()
            assertEquals(
                start.toInstant().toEpochMilli(),
                UpcomingStreamCountdown.futureStartMillis(supplemented, now.toInstant().toEpochMilli())
            )
        }
        val row = card.getObject("metadata").getObject("lockupMetadataViewModel")
            .getObject("metadata").getObject("contentMetadataViewModel").getArray("metadataRows").getObject(0)
        val parts = row.getArray("metadataParts")
        assertEquals(true, YoutubeUpcomingMetadata.isScheduleLabel("Kuhlelelwe umhlaka-2026-12-25 04:55"))
        assertEquals(false, YoutubeUpcomingMetadata.isScheduleLabel("Kuhlelelwe umhlaka-other"))
        parts.removeAt(1)
        for (item in collected(card, Localization("zu"))) {
            assertEquals(true, item.upcomingStatus)
            assertNull(item.uploadDate)
        }
    }

    private fun collected(card: JsonObject, locale: Localization?): List<StreamInfoItem> {
        val parser = locale?.let(TimeAgoPatternsManager::getTimeAgoParserFor)
        return listOf<StreamInfoItemExtractor>(
            YoutubeLockupStreamInfoItemExtractor(card, parser),
            YoutubeStreamInfoItemExtractor(card, parser)
        ).map { extractor ->
            StreamInfoItemsCollector(0).apply { commit(extractor) }.items.single()
        }
    }

    private fun fixture(): JsonObject = javaClass.getResourceAsStream("/youtube/scheduled-streams/lockup-premiere.json")!!.use {
        JsonParser.`object`().from(it).apply { put("contentId", "abcdefghijk") }
    }

    private fun schedulePart(card: JsonObject): JsonObject = card.getObject("metadata").getObject("lockupMetadataViewModel")
        .getObject("metadata").getObject("contentMetadataViewModel").getArray("metadataRows")
        .getObject(1).getArray("metadataParts").getObject(1)
}
