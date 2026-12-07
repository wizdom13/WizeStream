/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.kiosk.KioskBrowseInfo
import org.schabi.newpipe.extractor.kiosk.KioskBrowsePages
import org.schabi.newpipe.extractor.kiosk.KioskExtractor
import org.schabi.newpipe.extractor.plugin.KioskBrowseRequest
import org.schabi.newpipe.extractor.plugin.KioskFilterGroup
import org.schabi.newpipe.extractor.plugin.KioskFilterOptionsPage
import org.schabi.newpipe.extractor.plugin.KioskFilterProvider

/**
 * Ephemeral, worker-owned filtered browse session. Do not insert these results into the global
 * URL cache: equal provider URLs can represent different selections or profile-bound credentials.
 * A new selection, profile, locale or restored view must start a new session and first page.
 */
internal class KioskFilteredBrowseSession(
    private val service: StreamingService,
    private val provider: KioskFilterProvider,
    val request: KioskBrowseRequest,
    private val isCurrentOwner: () -> Boolean
) {
    private var nextPage: Page? = null

    @Volatile
    private var retired = false

    fun isCurrent(): Boolean = !retired && isCurrentOwner()

    fun retire() {
        retired = true
    }

    fun groups(): List<KioskFilterGroup> {
        requireCurrent()
        val groups = KioskFilterPolicy.schema(provider.describeKiosk(request))
        KioskFilterPolicy.validate(request, groups)
        requireCurrent()
        return groups
    }

    fun searchOptions(groupId: String, query: String, cursor: String?): KioskFilterOptionsPage {
        val group = requireNotNull(groups().find { it.id == groupId })
        KioskFilterPolicy.requireSearch(group, query, cursor)
        requireCurrent()
        val page = provider.searchKioskOptions(request, groupId, query, cursor)
        requireCurrent()
        check(cursor == null || cursor != page.nextCursor) { "Kiosk options cursor did not advance" }
        return page
    }

    /** First-page refresh retires all previous continuation objects even if fetching fails. */
    @Synchronized
    fun firstPage(): KioskBrowseInfo {
        nextPage = null
        val extractor = extractor()
        extractor.fetchPage()
        val result = KioskBrowseInfo.getInfo(extractor)
        requireCurrent()
        nextPage = result.nextPage
        return result
    }

    @Synchronized
    fun more(page: Page): InfoItemsPage<InfoItem> {
        requireCurrent()
        check(page === nextPage) { "Stale kiosk continuation; refresh the listing" }
        val result = KioskBrowsePages.mixed(extractor().getPage(page))
        requireCurrent()
        check(result.nextPage !== page) { "Kiosk continuation did not advance" }
        nextPage = result.nextPage
        return result
    }

    /** Creating the extractor validates provider-owned opaque option IDs without fetching a page. */
    fun validateSelection() {
        extractor()
    }

    private fun extractor(): KioskExtractor<*> {
        groups()
        requireCurrent()
        val extractor = provider.createFilteredKiosk(request)
        check(extractor.serviceId == service.serviceId && extractor.id == request.kioskId) {
            "Filtered extractor changed its service or kiosk identity"
        }
        extractor.forceLocalization(request.localization)
        extractor.forceContentCountry(request.contentCountry)
        requireCurrent()
        return extractor
    }

    private fun requireCurrent() {
        check(!Thread.currentThread().isInterrupted && isCurrent()) { "Kiosk browse session retired" }
    }
}
