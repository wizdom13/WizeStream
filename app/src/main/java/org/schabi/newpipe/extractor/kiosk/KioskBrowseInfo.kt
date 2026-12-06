/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.kiosk

import java.io.IOException
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.ListInfo
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.utils.ExtractorHelper

/** Mixed discovery results without changing the legacy stream-only KioskInfo contract. */
class KioskBrowseInfo private constructor(
    serviceId: Int,
    handler: ListLinkHandler,
    name: String
) : ListInfo<InfoItem>(serviceId, handler, name) {
    companion object {
        private const val serialVersionUID = 1L

        @JvmStatic
        @Throws(IOException::class, ExtractionException::class)
        fun getInfo(service: StreamingService, url: String): KioskBrowseInfo {
            val extractor = service.kioskList.getExtractorByUrl(url, null)
            extractor.fetchPage()
            return getInfo(extractor)
        }

        /** The extractor must already have fetched its first page. */
        @JvmStatic
        @Throws(ExtractionException::class)
        fun getInfo(extractor: KioskExtractor<*>): KioskBrowseInfo {
            val info = KioskBrowseInfo(extractor.serviceId, extractor.linkHandler, extractor.name)
            val page = KioskBrowsePages.mixed(ExtractorHelper.getItemsPageOrLogError(info, extractor))
            info.relatedItems = page.items
            info.nextPage = page.nextPage
            info.filteredCount = page.filteredCount
            // The extractor helper has already attached the provider errors.
            info.addAllErrors(page.errors.drop(info.errors.size))
            return info
        }

        @JvmStatic
        @Throws(IOException::class, ExtractionException::class)
        fun getMoreItems(service: StreamingService, url: String, page: Page): InfoItemsPage<InfoItem> {
            return KioskBrowsePages.mixed(service.kioskList.getExtractorByUrl(url, page).getPage(page))
        }
    }
}

/** Keep actual model classes, not unchecked list casts, at both API boundaries. */
internal object KioskBrowsePages {
    @JvmStatic
    fun streamsOnly(page: InfoItemsPage<*>): InfoItemsPage<StreamInfoItem> {
        return InfoItemsPage(page.items.filterIsInstance<StreamInfoItem>(), page.nextPage, page.errors, page.filteredCount)
    }

    fun mixed(page: InfoItemsPage<*>): InfoItemsPage<InfoItem> {
        val items = page.items.filterIsInstance<InfoItem>().filter {
            it is StreamInfoItem || it is PlaylistInfoItem || it is ChannelInfoItem
        }
        val errors = if (items.size == page.items.size) {
            page.errors
        } else {
            page.errors + ParsingException("Unsupported item type in kiosk")
        }
        return InfoItemsPage(items, page.nextPage, errors, page.filteredCount)
    }
}
