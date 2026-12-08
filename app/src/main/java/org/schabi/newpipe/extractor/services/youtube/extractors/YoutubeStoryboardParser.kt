/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.youtube.extractors

import org.schabi.newpipe.extractor.stream.Frameset

/** Storyboard qualities are independent. A malformed level must not erase valid siblings. */
internal object YoutubeStoryboardParser {
    private const val MAX_SPEC_LENGTH = 64 * 1024
    private const val MAX_LEVELS = 32
    private const val MAX_PAGES = 4096
    private const val MAX_URL_LENGTH = 4096
    private const val MAX_TOTAL_URL_LENGTH = 2_000_000L
    private const val MAX_SPRITE_PIXELS = 16_000_000L

    /** Reject unbounded optional metadata before keeping it beyond the response callback. */
    @JvmStatic
    fun retainableSpec(value: String?): String? = value?.takeIf { it.length <= MAX_SPEC_LENGTH && it.isNotBlank() }

    @JvmStatic
    fun select(preferred: String?, web: String?): List<Frameset> {
        return parse(preferred).ifEmpty { if (web == preferred) emptyList() else parse(web) }
    }

    internal fun parse(value: String?): List<Frameset> {
        if (value.isNullOrBlank() || value.length > MAX_SPEC_LENGTH) return emptyList()
        val spec = value.split('|', limit = MAX_LEVELS + 2)
        val template = spec.first()
        if (template.length > MAX_URL_LENGTH || !(template.startsWith("https://") || template.startsWith("http://"))) {
            return emptyList()
        }
        val result = mutableListOf<Frameset>()
        var remainingPages = MAX_PAGES
        var remainingCharacters = MAX_TOTAL_URL_LENGTH
        for (index in 1 until minOf(spec.size, MAX_LEVELS + 1)) {
            val parts = spec[index].split('#', limit = 9)
            if (parts.size != 8 || parts[7].isBlank()) continue
            val width = parts[0].toIntOrNull()?.takeIf { it > 0 } ?: continue
            val height = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: continue
            val count = parts[2].toIntOrNull()?.takeIf { it in 1 until Int.MAX_VALUE } ?: continue
            val columns = parts[3].toIntOrNull()?.takeIf { it > 0 } ?: continue
            val rows = parts[4].toIntOrNull()?.takeIf { it > 0 } ?: continue
            val duration = parts[5].toIntOrNull()?.takeIf { it > 0 } ?: continue
            val spriteWidth = width.toLong() * columns
            val spriteHeight = height.toLong() * rows
            val perPage = columns.toLong() * rows
            if (spriteWidth > MAX_SPRITE_PIXELS || spriteHeight > MAX_SPRITE_PIXELS ||
                spriteWidth * spriteHeight > MAX_SPRITE_PIXELS || perPage > Int.MAX_VALUE
            ) {
                continue
            }
            // Keep the original index: skipping a malformed quality must not renumber $L.
            val resolved = template.replace("\$L", (index - 1).toString()).replace("\$N", parts[6])
            val base = resolved + (if ('?' in resolved) "&" else "?") + "sigh=" + parts[7]
            if (base.length > MAX_URL_LENGTH) continue
            val multiple = base.contains("\$M")
            val pageCount = if (multiple) (count.toLong() + perPage - 1) / perPage else 1L
            if (pageCount > remainingPages) continue
            val pageTokenCount = if (multiple) base.split("\$M").size - 1 else 0
            val largestUrlLength = base.length.toLong() + pageTokenCount * 8L
            if (largestUrlLength > MAX_URL_LENGTH || largestUrlLength * pageCount > remainingCharacters) continue
            val urls = List(pageCount.toInt()) { page -> if (multiple) base.replace("\$M", page.toString()) else base }
            result.add(Frameset(urls, width, height, count, duration, columns, rows))
            remainingPages -= urls.size
            remainingCharacters -= urls.sumOf { it.length.toLong() }
        }
        return result
    }
}
