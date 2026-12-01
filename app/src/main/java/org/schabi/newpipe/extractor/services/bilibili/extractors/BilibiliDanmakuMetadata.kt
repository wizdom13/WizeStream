/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.extractor.services.bilibili.extractors

import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.services.bilibili.WatchDataCache

/** Cached StreamInfo can outlive the extractor's in-memory CID lookup. */
object BilibiliDanmakuMetadata {
    @JvmStatic
    @Throws(IOException::class, ExtractionException::class)
    fun contentId(cache: WatchDataCache, id: String, url: String, downloader: Downloader): Long {
        val cached = runCatching { cache.getCid(id) }.getOrNull()
        if (cached != null && cached > 0) return cached
        val parsed = url.toHttpUrlOrNull() ?: throw ParsingException("Invalid BiliBili video URL")
        val bvid = parsed.pathSegments.lastOrNull { it.startsWith("BV") }
            ?.takeIf { it.matches(Regex("BV[0-9A-Za-z]{10}")) }
            ?: throw ParsingException("BiliBili video metadata is unavailable")
        val partValue = parsed.queryParameter("p")
        val part = if (partValue == null) 1 else partValue.toIntOrNull() ?: throw ParsingException("Invalid BiliBili video part")
        if (part < 1) throw ParsingException("Invalid BiliBili video part")
        // Match the public metadata endpoint and empty-cookie policy used by the stream extractor.
        val response = BillibiliStreamExtractor.parseBilibiliResponse(
            downloader.get(
                "https://api.bilibili.com/x/web-interface/wbi/view?bvid=" + bvid,
                mapOf("Cookie" to listOf(""))
            )
        )
        val pages = response.getObject("data")?.getArray("pages").orEmpty()
        if (response.getInt("code") != 0 || part > pages.size) throw ParsingException("BiliBili video part is unavailable")
        val cid = (pages[part - 1] as? com.grack.nanojson.JsonObject)?.getLong("cid") ?: 0
        if (cid <= 0) throw ParsingException("BiliBili did not return a content ID")
        cache.setCid(id, cid)
        return cid
    }
}
