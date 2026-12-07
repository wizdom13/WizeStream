/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.kiosk.KioskExtractor
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.plugin.KioskBrowseRequest
import org.schabi.newpipe.extractor.plugin.KioskFilterGroup
import org.schabi.newpipe.extractor.plugin.KioskFilterKind
import org.schabi.newpipe.extractor.plugin.KioskFilterOption
import org.schabi.newpipe.extractor.plugin.KioskFilterOptionsPage
import org.schabi.newpipe.extractor.plugin.KioskFilterProvider
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class KioskFilteredBrowseSessionTest {
    private val service = ServiceList.YouTube
    private val url = "https://example.invalid/discovery"
    private val sort = KioskFilterGroup("sort", "Sort", KioskFilterKind.SORT, 1, false, listOf(KioskFilterOption("latest", "Latest"), KioskFilterOption("popular", "Popular")))
    private val tags = KioskFilterGroup("tag", "Tags", KioskFilterKind.TAG, 2, true, emptyList())

    @Test
    fun selectionsAreDetachedAndUnsupportedStaticOptionsAreRejected() {
        val selected = mutableListOf("latest")
        val map = mutableMapOf<String, List<String>>("sort" to selected)
        val request = request(map)
        selected[0] = "unknown"
        map.clear()
        assertEquals(mapOf("sort" to listOf("latest")), request.selections)
        KioskFilterPolicy.validate(request, listOf(sort, tags))
        assertThrows(IllegalArgumentException::class.java) {
            KioskFilterPolicy.validate(request(mapOf("sort" to listOf("unknown"))), listOf(sort, tags))
        }
        assertThrows(IllegalArgumentException::class.java) {
            KioskFilterPolicy.validate(request(mapOf("sort" to listOf("latest", "popular"))), listOf(sort, tags))
        }
        assertThrows(IllegalArgumentException::class.java) {
            KioskFilterPolicy.schema(listOf(sort, sort))
        }
    }

    @Test
    fun refreshSelectionAndOwnerChangesRetireContinuations() {
        val fixture = Fixture()
        var current = true
        val selected = request(mapOf("sort" to listOf("latest")))
        val session = KioskFilteredBrowseSession(service, fixture, selected) { current }
        val old = session.firstPage().nextPage
        val fresh = session.firstPage().nextPage
        assertFalse(old === fresh)
        assertThrows(IllegalStateException::class.java) { session.more(old) }
        val next = session.more(fresh)
        assertEquals("Next", next.items.single().name)
        assertSame(selected, fixture.requests.last())
        assertThrows(IllegalStateException::class.java) { session.more(fresh) }

        val second = session.firstPage().nextPage
        current = false
        assertThrows(IllegalStateException::class.java) { session.more(second) }
        assertThrows(IllegalStateException::class.java) { session.searchOptions("tag", "", null) }
    }

    @Test
    fun abandonedAutomaticRefreshKeepsTheDisplayedContinuation() {
        val fixture = Fixture()
        val selected = request(mapOf("sort" to listOf("latest")))
        val sessions = KioskRefreshSessions<KioskFilteredBrowseSession>(
            KioskFilteredBrowseSession::isCurrent,
            KioskFilteredBrowseSession::retire
        )
        val shown = KioskFilteredBrowseSession(service, fixture, selected) { true }
        sessions.replace(shown)
        val shownPage = shown.firstPage().nextPage
        val candidate = KioskFilteredBrowseSession(service, fixture, selected) { true }
        sessions.stage(candidate)
        candidate.firstPage()
        sessions.cancel()
        assertSame(shown, sessions.active)
        assertFalse(candidate.isCurrent())
        assertEquals("Next", shown.more(shownPage).items.single().name)
    }

    @Test
    fun acceptedAutomaticRefreshReplacesOnlyItsOwnContinuation() {
        val fixture = Fixture()
        val selected = request(mapOf("sort" to listOf("popular")))
        val sessions = KioskRefreshSessions<KioskFilteredBrowseSession>(
            KioskFilteredBrowseSession::isCurrent,
            KioskFilteredBrowseSession::retire
        )
        val shown = KioskFilteredBrowseSession(service, fixture, selected) { true }
        sessions.replace(shown)
        val old = shown.firstPage().nextPage
        val candidate = KioskFilteredBrowseSession(service, fixture, selected) { true }
        sessions.stage(candidate)
        val fresh = candidate.firstPage().nextPage
        assertSame(shown, sessions.active)
        org.junit.Assert.assertTrue(sessions.commit())
        assertFalse(shown.isCurrent())
        assertSame(candidate, sessions.active)
        assertThrows(IllegalStateException::class.java) { candidate.more(old) }
        assertEquals("Next", candidate.more(fresh).items.single().name)
        assertSame(selected, fixture.requests.last())
    }

    @Test
    fun retiredScopeCannotPublishAnAutomaticRefresh() {
        val fixture = Fixture()
        var current = true
        val selected = request(mapOf("sort" to listOf("latest")))
        val sessions = KioskRefreshSessions<KioskFilteredBrowseSession>(
            KioskFilteredBrowseSession::isCurrent,
            KioskFilteredBrowseSession::retire
        )
        val shown = KioskFilteredBrowseSession(service, fixture, selected) { current }
        sessions.replace(shown)
        shown.firstPage()
        val candidate = KioskFilteredBrowseSession(service, fixture, selected) { current }
        sessions.stage(candidate)
        candidate.firstPage()
        current = false
        assertFalse(sessions.commit())
        assertSame(shown, sessions.active)
        assertFalse(candidate.isCurrent())
    }

    @Test
    fun supersededRefreshAndViewRetirementNeverRetainExtraSessions() {
        val fixture = Fixture()
        val selected = request(mapOf("sort" to listOf("latest")))
        val sessions = KioskRefreshSessions<KioskFilteredBrowseSession>(
            KioskFilteredBrowseSession::isCurrent,
            KioskFilteredBrowseSession::retire
        )
        val shown = KioskFilteredBrowseSession(service, fixture, selected) { true }
        sessions.replace(shown)
        val page = shown.firstPage().nextPage
        val superseded = KioskFilteredBrowseSession(service, fixture, selected) { true }
        sessions.stage(superseded)
        superseded.firstPage()
        val replacement = KioskFilteredBrowseSession(service, fixture, selected) { true }
        sessions.stage(replacement)
        assertFalse(superseded.isCurrent())
        assertSame(shown, sessions.active)
        assertEquals("Next", shown.more(page).items.single().name)

        replacement.firstPage()
        sessions.clear()
        assertFalse(shown.isCurrent())
        assertFalse(replacement.isCurrent())
        org.junit.Assert.assertNull(sessions.active)
        assertFalse(sessions.commit())
    }

    @Test
    fun dynamicMetadataUsesExactSelectionAndRejectsUnboundedOrRepeatedCursor() {
        val fixture = Fixture()
        val selected = request(mapOf("tag" to listOf("music")))
        val session = KioskFilteredBrowseSession(service, fixture, selected) { true }
        val options = session.searchOptions("tag", "mu", null)
        assertEquals("music", options.options.single().id)
        assertSame(selected, fixture.requests.last())
        assertThrows(IllegalArgumentException::class.java) { session.searchOptions("sort", "", null) }
        assertThrows(IllegalArgumentException::class.java) { session.searchOptions("tag", "a".repeat(129), null) }
        assertThrows(IllegalStateException::class.java) { session.searchOptions("tag", "mu", "cursor") }
    }

    private fun request(selections: Map<String, List<String>>) = KioskBrowseRequest("fixture", Localization.DEFAULT, ContentCountry.DEFAULT, selections)

    private inner class Fixture : KioskFilterProvider {
        val requests = mutableListOf<KioskBrowseRequest>()

        override fun describeKiosk(request: KioskBrowseRequest): List<KioskFilterGroup> = listOf(sort, tags)

        override fun searchKioskOptions(request: KioskBrowseRequest, groupId: String, query: String, cursor: String?): KioskFilterOptionsPage {
            requests.add(request)
            return KioskFilterOptionsPage(listOf(KioskFilterOption("music", "Music")), "cursor")
        }

        override fun createFilteredKiosk(request: KioskBrowseRequest): KioskExtractor<*> {
            requests.add(request)
            @Suppress("UNCHECKED_CAST")
            val extractor = mock(KioskExtractor::class.java) as KioskExtractor<InfoItem>
            val page = Page("$url?page=2")
            `when`(extractor.service).thenReturn(service)
            `when`(extractor.serviceId).thenReturn(service.serviceId)
            `when`(extractor.id).thenReturn(request.kioskId)
            `when`(extractor.name).thenReturn("Fixture")
            `when`(extractor.linkHandler).thenReturn(ListLinkHandler(url, url, request.kioskId, emptyList(), emptyList()))
            `when`(extractor.initialPage).thenReturn(InfoItemsPage(listOf(item("First")), page, emptyList()))
            `when`(extractor.getPage(org.mockito.ArgumentMatchers.any(Page::class.java))).thenReturn(InfoItemsPage(listOf(item("Next")), null, emptyList()))
            return extractor
        }

        private fun item(name: String): InfoItem = StreamInfoItem(service.serviceId, "$url/$name", name, StreamType.VIDEO_STREAM)
    }
}
