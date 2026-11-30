/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import java.io.InputStream
import java.io.OutputStream
import org.schabi.newpipe.extractor.exceptions.ParsingException

object RssOpml {
    @JvmStatic
    fun read(input: InputStream): List<RssSubscription> {
        val root = RssXml.read(input, RssLimits.OPML_BYTES)
        if (root.name != "opml" || root.namespace.isNotEmpty()) throw ParsingException("Not an OPML document")
        val body = root.child("body") ?: throw ParsingException("OPML has no body")
        val subscriptions = linkedMapOf<String, RssSubscription>()
        var outlines = 0
        fun visit(node: RssXml.Node) {
            if (node.name != "outline" || node.namespace.isNotEmpty()) return
            if (++outlines > 5000) throw ParsingException("OPML contains too many outlines")
            node.attributes["xmlUrl"]?.let { raw ->
                val url = runCatching { RssLinks.normalizeFeedUrl(raw) }.getOrNull()
                if (url != null) {
                    val title = (node.attributes["title"] ?: node.attributes["text"]).orEmpty().trim()
                        .take(RssLimits.TITLE_LENGTH).ifEmpty { url }
                    subscriptions.putIfAbsent(url, RssSubscription(url, title))
                    if (subscriptions.size > RssLimits.OPML_SUBSCRIPTIONS) throw ParsingException("OPML contains more than ${RssLimits.OPML_SUBSCRIPTIONS} feeds")
                }
            }
            node.children.forEach(::visit)
        }
        body.children.forEach(::visit)
        return subscriptions.values.toList()
    }

    @JvmStatic
    fun write(subscriptions: List<RssSubscription>, output: OutputStream) {
        require(subscriptions.size <= RssLimits.OPML_SUBSCRIPTIONS) { "Too many podcast subscriptions" }
        val normalized = subscriptions.map { RssSubscription(RssLinks.normalizeFeedUrl(it.feedUrl), it.title.take(RssLimits.TITLE_LENGTH)) }
            .distinctBy { it.feedUrl }
        val xml = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<opml version=\"2.0\">\n<head><title>WizeStream podcasts</title></head>\n<body>\n")
            normalized.forEach {
                val title = escape(it.title.ifBlank { it.feedUrl })
                append("<outline type=\"rss\" text=\"").append(title).append("\" title=\"").append(title)
                    .append("\" xmlUrl=\"").append(escape(it.feedUrl)).append("\"/>\n")
            }
            append("</body>\n</opml>\n")
        }
        val bytes = xml.toByteArray(Charsets.UTF_8)
        require(bytes.size <= RssLimits.OPML_BYTES) { "Podcast subscriptions exceed the OPML size limit" }
        output.write(bytes)
    }

    private fun escape(value: String): String = buildString {
        var offset = 0
        while (offset < value.length) {
            val codePoint = Character.codePointAt(value, offset)
            offset += Character.charCount(codePoint)
            when (codePoint) {
                '&'.code -> append("&amp;")
                '<'.code -> append("&lt;")
                '>'.code -> append("&gt;")
                '"'.code -> append("&quot;")
                '\''.code -> append("&apos;")
                '\n'.code -> append("&#10;")
                '\r'.code -> append("&#13;")
                '\t'.code -> append("&#9;")
                else -> if (codePoint in 0x20..0xD7FF || codePoint in 0xE000..0xFFFD || codePoint in 0x10000..0x10FFFF) appendCodePoint(codePoint)
            }
        }
    }
}
