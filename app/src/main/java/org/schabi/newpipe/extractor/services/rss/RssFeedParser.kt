/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import java.io.InputStream
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale
import org.jsoup.Jsoup
import org.schabi.newpipe.extractor.exceptions.ParsingException

/** RSS 2.0 and Atom enclosures; external catalogs and HTML discovery are deliberately separate. */
object RssFeedParser {
    @JvmStatic
    fun parse(input: InputStream, feedUrl: String, responseUrl: String = feedUrl): RssFeed {
        val identity = RssLinks.normalizeFeedUrl(feedUrl)
        val base = RssLinks.normalizeFeedUrl(responseUrl)
        val episodes = linkedMapOf<String, RssEpisode>()
        val inheritExplicit = mutableSetOf<String>()
        val root = RssXml.read(input, RssLimits.DOCUMENT_BYTES, base) { entry ->
            val rating = explicit(entry)
            val episode = episode(entry, rating == true) ?: return@read
            // Repeated GUIDs retain the first episode, its rating and its position.
            if (episodes.putIfAbsent(episode.id, episode) == null && rating == null) {
                inheritExplicit.add(episode.id)
            }
            if (episodes.size > RssLimits.EPISODES) {
                throw ParsingException("Podcast feed contains more than ${RssLimits.EPISODES} unique playable episodes")
            }
        }
        val atom = root.name == "feed" && root.namespace == RssXml.ATOM
        val channel = when {
            atom -> root

            root.name == "rss" && root.namespace.isEmpty() -> root.child("channel")
                ?: throw ParsingException("RSS has no channel")

            else -> throw ParsingException("This URL is not an RSS or Atom feed")
        }
        val namespace = if (atom) RssXml.ATOM else ""
        val title = titleText(channel.child("title", namespace), atom)
        if (title.isBlank()) throw ParsingException("The podcast feed has no title")
        val metadata = RssFeedMetadata(
            url = identity,
            title = title,
            description = if (atom) atomContent(channel.child("subtitle", namespace)) else description(channel),
            imageUrl = image(channel, atom),
            websiteUrl = if (atom) alternate(channel) else channel.child("link")?.let { it.url(it.value(RssLimits.URL_LENGTH + 1)) },
            author = author(channel, atom)
        )
        // Channel metadata may follow the last item. Apply defaults only after a complete parse.
        val explicitFeed = explicit(channel) == true
        val resolved = episodes.values.map { episode ->
            val inherit = explicitFeed && episode.id in inheritExplicit
            if (episode.title.isNotBlank() && !inherit) {
                episode
            } else {
                episode.copy(title = episode.title.ifBlank { title }, explicit = episode.explicit || inherit)
            }
        }
        val categories = channel.children.asSequence()
            .filter { it.name == "category" && it.namespace == RssXml.ITUNES }
            .flatMap { sequenceOf(it) + it.children.asSequence().filter { child -> child.name == "category" && child.namespace == RssXml.ITUNES } }
            .mapNotNull { it.attributes["text"]?.trim()?.take(128)?.takeIf(String::isNotBlank) }
            .distinct().take(16).toList()
        return RssFeed(metadata, resolved, categories)
    }

    private fun episode(entry: RssXml.Node, isExplicit: Boolean): RssEpisode? {
        val atom = entry.namespace == RssXml.ATOM
        val namespace = entry.namespace
        val enclosures = enclosures(entry, atom)
        if (enclosures.isEmpty()) return null
        val rawId = entry.child(if (atom) "id" else "guid", namespace)?.value(RssLimits.ID_LENGTH + 1).orEmpty()
        if (rawId.length > RssLimits.ID_LENGTH) throw ParsingException("Podcast episode ID is too long")
        // GUIDs and Atom IDs are opaque. Do not resolve or normalize them as URLs.
        val id = rawId.ifBlank { enclosures.first().url }
        val published = entry.child(if (atom) "published" else "pubDate", namespace)?.value(256)
            ?: if (atom) entry.child("updated", namespace)?.value(256) else entry.child("date", RssXml.DC)?.value(256)
        return RssEpisode(
            id = id,
            title = titleText(entry.child("title", namespace), atom),
            description = if (atom) {
                atomContent(entry.child("content", namespace)).ifBlank { atomContent(entry.child("summary", namespace)) }
            } else {
                description(entry)
            },
            linkUrl = if (atom) alternate(entry) else entry.child("link")?.let { it.url(it.value(RssLimits.URL_LENGTH + 1)) },
            imageUrl = image(entry, atom),
            author = author(entry, atom),
            publishedAt = date(published),
            durationSeconds = duration(itunes(entry, "duration")?.value(128)),
            enclosures = enclosures,
            explicit = isExplicit
        )
    }

    private fun description(node: RssXml.Node): String = node.child("encoded", RssXml.CONTENT)?.value()?.takeIf { it.isNotEmpty() }
        ?: node.child("description")?.value()?.takeIf { it.isNotEmpty() }
        ?: itunes(node, "summary")?.value().orEmpty()

    private fun titleText(node: RssXml.Node?, atom: Boolean): String {
        val raw = node?.value(RssLimits.TITLE_LENGTH).orEmpty()
        return if (atom && node?.attributes?.get("type") == "html") Jsoup.parseBodyFragment(raw).text().take(RssLimits.TITLE_LENGTH) else raw
    }

    private fun atomContent(node: RssXml.Node?): String {
        val text = node?.value().orEmpty()
        if (node?.attributes?.get("type") == "html") return text
        // Plain Atom text and the text of an XHTML construct must remain literal when the
        // common details renderer treats descriptions as HTML.
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").take(RssLimits.DESCRIPTION_LENGTH)
    }

    private fun author(node: RssXml.Node, atom: Boolean): String? = (
        if (atom) node.child("author", RssXml.ATOM)?.child("name", RssXml.ATOM)?.value(RssLimits.TITLE_LENGTH) else null
        )?.takeIf { it.isNotBlank() }
        ?: itunes(node, "author")?.value(RssLimits.TITLE_LENGTH)?.takeIf { it.isNotBlank() }
        ?: node.child("creator", RssXml.DC)?.value(RssLimits.TITLE_LENGTH)?.takeIf { it.isNotBlank() }
        ?: node.child("author")?.value(RssLimits.TITLE_LENGTH)?.takeIf { it.isNotBlank() }
        ?: node.child("managingEditor")?.value(RssLimits.TITLE_LENGTH)?.takeIf { it.isNotBlank() }

    private fun image(node: RssXml.Node, atom: Boolean): String? {
        itunes(node, "image")?.let { it.url(it.attributes["href"]) }?.let { return it }
        node.child("thumbnail", RssXml.MEDIA)?.let { it.url(it.attributes["url"]) }?.let { return it }
        if (atom) {
            for (name in listOf("logo", "icon")) node.child(name, RssXml.ATOM)?.let { it.url(it.value(RssLimits.URL_LENGTH + 1)) }?.let { return it }
        }
        return node.child("image")?.child("url")?.let { it.url(it.value(RssLimits.URL_LENGTH + 1)) }
    }

    private fun alternate(node: RssXml.Node): String? = node.children.firstOrNull {
        it.name == "link" && it.namespace == RssXml.ATOM && it.attributes["rel"].orEmpty() in setOf("", "alternate")
    }?.let { it.url(it.attributes["href"]) }

    private fun enclosures(node: RssXml.Node, atom: Boolean): List<RssEnclosure> {
        val result = linkedMapOf<String, RssEnclosure>()
        node.children.filter {
            if (atom) {
                it.name == "link" && it.namespace == RssXml.ATOM && it.attributes["rel"] == "enclosure"
            } else {
                it.name == "enclosure" && it.namespace.isEmpty()
            }
        }.forEach { enclosure ->
            val url = enclosure.url(enclosure.attributes[if (atom) "href" else "url"]) ?: return@forEach
            val mime = enclosure.attributes["type"].orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
            val normalizedMime = RssMedia.mimeType(url, mime) ?: return@forEach
            val length = enclosure.attributes["length"]?.toLongOrNull()?.takeIf { it >= 0 } ?: -1
            result.putIfAbsent(url, RssEnclosure(url, normalizedMime, length))
            if (result.size > RssLimits.ENCLOSURES) throw ParsingException("Podcast episode has too many enclosures")
        }
        return result.values.toList()
    }

    private fun itunes(node: RssXml.Node, name: String): RssXml.Node? = node.child(name, RssXml.ITUNES)
        ?: node.child(name, RssXml.ITUNES.replace("http:", "https:"))

    private fun explicit(node: RssXml.Node): Boolean? = when (itunes(node, "explicit")?.value(32)?.lowercase(Locale.ROOT)) {
        "yes", "true", "explicit" -> true
        "no", "false", "clean" -> false
        else -> null
    }

    private fun duration(value: String?): Long {
        val text = value?.trim() ?: return -1
        val parts = text.split(':')
        if (parts.size !in 1..3) return -1
        var total = 0L
        parts.forEachIndexed { index, part ->
            val number = part.toLongOrNull()?.takeIf { it >= 0 } ?: return -1
            if (index > 0 && number >= 60) return -1
            if (total > (Long.MAX_VALUE - number) / 60) return -1
            total = total * 60 + number
        }
        return total
    }

    private fun date(value: String?): String? {
        val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        runCatching { OffsetDateTime.parse(text).toString() }.getOrNull()?.let { return it }
        runCatching { OffsetDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toString() }.getOrNull()?.let { return it }
        for (pattern in listOf("EEE, d MMM uuuu HH:mm:ss z", "d MMM uuuu HH:mm:ss z", "EEE, d MMM yy HH:mm:ss z")) {
            val formatter = DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern).toFormatter(Locale.US)
            runCatching { ZonedDateTime.parse(text, formatter).toOffsetDateTime().toString() }.getOrNull()?.let { return it }
        }
        return null
    }
}
