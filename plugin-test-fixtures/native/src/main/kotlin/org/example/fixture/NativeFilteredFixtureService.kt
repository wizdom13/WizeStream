/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.example.fixture

import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.kiosk.KioskExtractor
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.plugin.KioskBrowseRequest
import org.schabi.newpipe.extractor.plugin.KioskFilterGroup
import org.schabi.newpipe.extractor.plugin.KioskFilterKind
import org.schabi.newpipe.extractor.plugin.KioskFilterOption
import org.schabi.newpipe.extractor.plugin.KioskFilterOptionsPage
import org.schabi.newpipe.extractor.plugin.KioskFilterProvider
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCapabilities
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry
import org.schabi.newpipe.extractor.plugin.TagCatalogProvider
import org.schabi.newpipe.extractor.plugin.TagCombination
import org.schabi.newpipe.extractor.plugin.TagContentPage
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagOptionsPage
import org.schabi.newpipe.extractor.plugin.TagOptionsRequest
import org.schabi.newpipe.extractor.plugin.TagPage
import org.schabi.newpipe.extractor.plugin.TagQueryContext
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/** Test-only capability: no request leaves the synthetic fixture provider. */
class NativeFilteredFixtureService(id: Int) : FixtureService(id, "Native fixture", FixtureData.NATIVE_BASE), KioskFilterProvider, TagCatalogProvider {
    private val groups = listOf(
        KioskFilterGroup("sort", "Sort", KioskFilterKind.SORT, 1, false, listOf(KioskFilterOption("recent", "Recent"), KioskFilterOption("popular", "Popular"))),
        KioskFilterGroup("period", "Period", KioskFilterKind.PERIOD, 1, false, listOf(KioskFilterOption("week", "Week"), KioskFilterOption("month", "Month"))),
        KioskFilterGroup("category", "Category", KioskFilterKind.CATEGORY, 1, false, listOf(KioskFilterOption("learning", "Learning"))),
        KioskFilterGroup("tag", "Topic", KioskFilterKind.TAG, 2, true, emptyList())
    )
    private val tags = listOf(KioskFilterOption("music", "Music"), KioskFilterOption("science", "Science"), KioskFilterOption("nature", "Nature"))

    override fun getTagCapabilities(context: TagQueryContext): TagCapabilities =
        TagCapabilities(true, true, emptyList(), emptyList(), setOf(TagCombination.ALL), false, false)

    override fun getTags(request: TagBrowseRequest, cursor: String?): TagPage {
        require(request.selections.isEmpty())
        val matches = tags.filter { it.label.contains(request.query, ignoreCase = true) }
        val offset = if (cursor == null) 0 else requireNotNull(cursor.toIntOrNull())
        require(offset >= 0 && (offset == 0 || offset < matches.size))
        val page = matches.drop(offset).take(request.pageSize)
        val next = offset + page.size
        return TagPage(page.map { TagCatalogEntry(it.id, it.label, null) }, next.takeIf { it < matches.size }?.toString())
    }

    override fun getTagContent(request: TagContentRequest, cursor: String?): TagContentPage {
        require(request.selections.isEmpty() && request.excludedTagIds.isEmpty() && request.combination == TagCombination.ALL)
        val tag = tags.single { it.id == request.tagIds.single() }
        require(cursor == null)
        return TagContentPage(listOf(StreamInfoItem(serviceId, "$baseUrl/watch/first", tag.label, StreamType.VIDEO_STREAM)), emptyList(), null)
    }

    override fun searchTagOptions(request: TagOptionsRequest, cursor: String?): TagOptionsPage =
        throw IllegalArgumentException("No fixture tag filters")

    override fun describeKiosk(request: KioskBrowseRequest): List<KioskFilterGroup> {
        validate(request)
        return groups
    }

    override fun searchKioskOptions(request: KioskBrowseRequest, groupId: String, query: String, cursor: String?): KioskFilterOptionsPage {
        validate(request)
        require(groupId == "tag")
        val offset = when (cursor) {
            null -> 0
            "next:$query" -> 2
            else -> throw IllegalArgumentException("Invalid fixture cursor")
        }
        val matches = tags.filter { it.label.contains(query, ignoreCase = true) }
        return KioskFilterOptionsPage(matches.drop(offset).take(2), if (offset + 2 < matches.size) "next:$query" else null)
    }

    override fun createFilteredKiosk(request: KioskBrowseRequest): KioskExtractor<StreamInfoItem> {
        validate(request)
        val selection = listOf("sort", "period", "tag").joinToString("/") { request.selections[it].orEmpty().joinToString(",").ifEmpty { "default" } }
        val token = request.localization.localizationCode + ":" + request.contentCountry.countryCode + ":" +
            request.selections.toSortedMap().entries.joinToString(";") { (key, ids) -> "$key=${ids.joinToString(",")}" }
        val base = "$baseUrl/kiosk/live"
        val handler = ListLinkHandler(base, base, request.kioskId, emptyList(), emptyList())
        return object : KioskExtractor<StreamInfoItem>(this, handler, request.kioskId) {
            override fun onFetchPage(downloader: Downloader) = Unit
            override fun getName(): String = "Fixture discovery"
            private fun item(name: String, suffix: String) = StreamInfoItem(serviceId, "$baseUrl/watch/$suffix", name, StreamType.VIDEO_STREAM)
            override fun getInitialPage(): InfoItemsPage<StreamInfoItem> = InfoItemsPage(listOf(item(selection, "first")), Page("$base?page=2", token), emptyList())
            override fun getPage(page: Page): InfoItemsPage<StreamInfoItem> {
                require(page.id == token && page.url == "$base?page=2")
                return InfoItemsPage(listOf(item("Next $selection", "second")), null, emptyList())
            }
        }
    }

    private fun validate(request: KioskBrowseRequest) {
        require(request.kioskId == "live")
        val byId = groups.associateBy { it.id }
        for ((key, ids) in request.selections) {
            val group = requireNotNull(byId[key])
            val allowed = if (group.searchable) tags else group.options
            require(ids.size <= group.maxSelections && ids.all { id -> allowed.any { it.id == id } })
        }
    }
}
