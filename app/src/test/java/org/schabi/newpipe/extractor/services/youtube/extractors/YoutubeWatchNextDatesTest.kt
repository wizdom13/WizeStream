/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonParser
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.schabi.newpipe.extractor.Extractor
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.WatchDataCache
import org.schabi.newpipe.extractor.stream.StreamInfoItem

class YoutubeWatchNextDatesTest {
    private val downloader = NewPipe.getDownloader()
    private val locale = NewPipe.getPreferredLocalization()
    private val country = NewPipe.getPreferredContentCountry()

    @Before
    fun setup() {
        NewPipe.init(mock(Downloader::class.java))
    }

    @After
    fun restore() {
        NewPipe.init(downloader, locale, country)
    }

    @Test
    fun watchNextUsesServiceAndForcedLanguageWithoutChangingPlayerLocale() {
        val service = ServiceList.YouTube
        val extractor = YoutubeDiagnosticStreamExtractor(
            service,
            service.streamLHFactory.fromUrl("https://www.youtube.com/watch?v=LWQUdKwde74"),
            WatchDataCache()
        )
        assertEquals(service.localization.languageCode, YoutubeWatchNextDates.requestLocale(extractor).localizationCode)
        extractor.forceLocalization(Localization("ru", "RU"))
        assertEquals("ru", YoutubeWatchNextDates.requestLocale(extractor).localizationCode)
        assertEquals("en", YoutubeWatchNextDates.REQUEST_LOCALE.localizationCode)
    }

    @Test
    fun englishProviderDatesStillParseOnBothRoutes() {
        for (nested in listOf(false, true)) {
            val item = related(lockup("2 days ago"), nested)
            assertEquals("2 days ago", item.textualUploadDate)
            assertNotNull(item.uploadDate)
            assertEquals("Last Week Tonight", item.uploaderName)
        }
    }

    @Test
    fun compactAccessibleAndLocalizedDatesSurviveCollection() {
        for (date in listOf("3h ago", "9 days ago", "izinsuku 2")) {
            val item = related(lockup("", date), true)
            assertEquals(date, item.textualUploadDate)
            assertNotNull(item.uploadDate)
        }
        val compact = """{"compactVideoRenderer":{"videoId":"abcdefghijk","title":{"simpleText":"Video"},
            "publishedTimeText":{"simpleText":"45 minutes ago"}}}"""
        assertNotNull(related(compact, false).uploadDate)
    }

    @Test
    fun nonEnglishTitleIsPreservedInBothRelatedLayouts() {
        for (nested in listOf(false, true)) {
            val item = related(lockup("2 days ago").replace("Example title", "Русское название"), nested)
            assertEquals("Русское название", item.name)
            assertNotNull(item.uploadDate)
        }
    }

    @Test
    fun fallbackTitleStillRetainsTheDate() {
        val item = related(lockup("2 days ago").replace("Example title", ""), true)
        assertEquals("YouTube video", item.name)
        assertNotNull(item.uploadDate)
    }

    @Test
    fun impreciseLabelsStayTextualAndCountsAreNotDates() {
        val item = related(lockup("Yesterday"), false)
        assertEquals("Yesterday", item.textualUploadDate)
        assertNull(item.uploadDate)
        for (text in listOf("44K views", "Last Week Tonight", "123 watching", "")) {
            assertNull(related(lockup(text), true).textualUploadDate)
        }
        assertNull(related(lockup("2 days ago", views = "123 watching"), false).textualUploadDate)
        assertNull(related(lockup("2 days ago", extra = "\"upcomingEventData\":{},"), true).textualUploadDate)
    }

    private fun lockup(date: String, label: String = "", views: String = "44K views", extra: String = ""): String = """
        {"lockupViewModel":{$extra"contentType":"LOCKUP_CONTENT_TYPE_VIDEO","contentId":"abcdefghijk",
          "contentImage":{"thumbnailViewModel":{}},
          "metadata":{"lockupMetadataViewModel":{"title":{"content":"Example title"},
            "metadata":{"contentMetadataViewModel":{"metadataRows":[
              {"metadataParts":[{"text":{"content":"Last Week Tonight"}}]},
              {"metadataParts":[{"text":{"content":"$views"}},{"text":{"content":"$date"},"accessibilityLabel":"$label"}]}
            ]}}}}}}
    """.trimIndent()

    private fun related(card: String, nested: Boolean): StreamInfoItem {
        val service = ServiceList.YouTube
        val extractor = YoutubeDiagnosticStreamExtractor(
            service,
            service.streamLHFactory.fromUrl("https://www.youtube.com/watch?v=LWQUdKwde74"),
            WatchDataCache()
        )
        val entry = if (nested) """{"itemSectionRenderer":{"contents":[$card]}}""" else card
        val response = JsonParser.`object`().from(
            """{"contents":{"twoColumnWatchNextResults":{"secondaryResults":{"secondaryResults":{"results":[$entry]}}}}}"""
        )
        Extractor::class.java.getDeclaredField("pageFetched").apply { isAccessible = true }.setBoolean(extractor, true)
        YoutubeStreamExtractor::class.java.getDeclaredField("nextResponse").apply { isAccessible = true }.set(extractor, response)
        return checkNotNull(extractor.relatedItems).items.single() as StreamInfoItem
    }
}
