/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.kiosk

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandlerFactory
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.search.filter.FilterItem
import org.schabi.newpipe.extractor.services.bandcamp.BandcampService
import org.schabi.newpipe.extractor.stream.StreamInfoItem

class KioskLocaleSnapshotTest {
    private val originalDownloader = NewPipe.getDownloader()
    private val originalCountry = NewPipe.getPreferredContentCountry()
    private val originalLocalization = NewPipe.getPreferredLocalization()
    private val us = ContentCountry("US")
    private val ca = ContentCountry("CA")
    private val usEnglish = Localization("en", "US")
    private val caFrench = Localization("fr", "CA")
    private val service = object : BandcampService(ServiceList.FIRST_DYNAMIC_PLUGIN_ID) {
        override fun getSupportedCountries(): List<ContentCountry> = listOf(us, ca)
        override fun getSupportedLocalizations(): List<Localization> = listOf(usEnglish, caFrench)
    }

    @Before
    fun setUp() {
        NewPipe.init(mock(Downloader::class.java), usEnglish, us)
    }

    @After
    fun restore() {
        NewPipe.init(originalDownloader, originalLocalization, originalCountry)
    }

    @Test
    fun newKioskUsesNewCountryWhileAlreadyCreatedExtractorKeepsItsSnapshot() {
        val kiosks = kiosks(service)
        val first = kiosks.defaultKioskExtractor
        assertEquals(us, first.extractorContentCountry)
        assertEquals(usEnglish, first.extractorLocalization)

        NewPipe.setupLocalization(caFrench, ca)
        val continuation = kiosks.getExtractorById("fixture", Page("https://fixture.test/discovery?page=2"))
        assertEquals(ca, continuation.extractorContentCountry)
        assertEquals(caFrench, continuation.extractorLocalization)
        assertEquals(us, first.extractorContentCountry)
        assertEquals(usEnglish, first.extractorLocalization)
    }

    @Test
    fun unsupportedPreferencesKeepProviderFallbackAndExplicitOverridesRemainCompatible() {
        NewPipe.setupLocalization(Localization("ja", "JP"), ContentCountry("JP"))
        val kiosks = kiosks(service)
        val fallback = kiosks.defaultKioskExtractor
        assertEquals(ContentCountry.DEFAULT, fallback.extractorContentCountry)
        assertEquals(Localization.DEFAULT, fallback.extractorLocalization)

        kiosks.forceContentCountry(ca)
        kiosks.forceLocalization(caFrench)
        val forced = kiosks.defaultKioskExtractor
        assertEquals(ca, forced.extractorContentCountry)
        assertEquals(caFrench, forced.extractorLocalization)
    }

    private fun kiosks(service: StreamingService): KioskList {
        val handler = object : ListLinkHandlerFactory() {
            override fun getId(url: String): String = "fixture"
            override fun onAcceptUrl(url: String): Boolean = url.startsWith("https://fixture.test/")
            override fun getUrl(id: String, contentFilter: List<FilterItem>?, sortFilter: List<FilterItem>?): String = "https://fixture.test/discovery"
        }
        return KioskList(service).apply {
            addKioskEntry({ owner, url, id ->
                object : KioskExtractor<StreamInfoItem>(owner, handler.fromUrl(url), id) {
                    override fun getName(): String = "Fixture"
                    override fun onFetchPage(downloader: Downloader) = Unit
                    override fun getInitialPage(): InfoItemsPage<StreamInfoItem> = InfoItemsPage.emptyPage()
                    override fun getPage(page: Page): InfoItemsPage<StreamInfoItem> = InfoItemsPage.emptyPage()
                }
            }, handler, "fixture")
            setDefaultKiosk("fixture")
        }
    }
}
