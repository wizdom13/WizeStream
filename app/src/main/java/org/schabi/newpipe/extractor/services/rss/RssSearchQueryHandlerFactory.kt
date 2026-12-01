/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandlerFactory
import org.schabi.newpipe.extractor.search.filter.FilterItem

/** Podcast Index's documented, keyless show search; no paging or filter parameters. */
internal object RssSearchQueryHandlerFactory : SearchQueryHandlerFactory() {
    const val ENDPOINT = "https://api.podcastindex.org/search"
    const val MAX_QUERY_LENGTH = 512

    override fun getUrl(query: String, selectedContentFilter: List<FilterItem>?, selectedSortFilter: List<FilterItem>?): String {
        if (query.isBlank() || query.length > MAX_QUERY_LENGTH || query.any { it.code < 32 || it.code == 127 }) {
            throw ParsingException("Enter a podcast search query of up to $MAX_QUERY_LENGTH characters")
        }
        if (!selectedContentFilter.isNullOrEmpty() || !selectedSortFilter.isNullOrEmpty()) {
            throw ContentNotSupportedException("Podcast Index show search uses relevance order without additional filters")
        }
        return "$ENDPOINT?term=${URLEncoder.encode(query, "UTF-8")}"
    }

    override fun getSearchString(url: String): String = runCatching {
        val uri = URI(url)
        if (uri.scheme != "https" || uri.host != "api.podcastindex.org" || uri.port !in setOf(-1, 443) ||
            uri.rawUserInfo != null || uri.rawFragment != null || uri.rawPath != "/search"
        ) {
            return ""
        }
        val parts = uri.rawQuery.orEmpty().split('=', limit = 2)
        if (parts.size != 2 || parts[0] != "term" || '&' in parts[1]) return ""
        URLDecoder.decode(parts[1], "UTF-8").also { getUrl(it, emptyList(), emptyList()) }
    }.getOrDefault("")
}
