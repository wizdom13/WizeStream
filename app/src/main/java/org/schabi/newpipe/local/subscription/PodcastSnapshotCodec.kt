/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import java.io.IOException
import java.net.URI
import java.time.OffsetDateTime
import org.schabi.newpipe.extractor.services.rss.RssEnclosure
import org.schabi.newpipe.extractor.services.rss.RssEpisode
import org.schabi.newpipe.extractor.services.rss.RssEpisodeSnapshot
import org.schabi.newpipe.extractor.services.rss.RssFeedMetadata

/** Versioned, bounded metadata; media bytes are never kept in the snapshot store. */
internal object PodcastSnapshotCodec {
    const val MAX_BYTES = 256 * 1024

    fun encode(snapshot: RssEpisodeSnapshot): ByteArray {
        validate(snapshot)
        return JsonWriter.string().`object`(toJson(snapshot)).done().toByteArray(Charsets.UTF_8).also {
            if (it.size > MAX_BYTES) throw IOException("Podcast episode metadata is too large")
        }
    }

    fun decode(bytes: ByteArray): RssEpisodeSnapshot {
        if (bytes.size > MAX_BYTES) throw IOException("Podcast episode metadata is too large")
        return try {
            fromJson(JsonParser.`object`().from(bytes.toString(Charsets.UTF_8)))
        } catch (error: Exception) {
            throw IOException("Invalid podcast episode metadata", error)
        }
    }

    fun toJson(snapshot: RssEpisodeSnapshot): JsonObject = JsonObject().apply {
        put("version", 1)
        put(
            "feed",
            JsonObject().apply {
                put("url", snapshot.feed.url)
                put("title", snapshot.feed.title)
                put("description", snapshot.feed.description)
                put("imageUrl", snapshot.feed.imageUrl)
                put("websiteUrl", snapshot.feed.websiteUrl)
                put("author", snapshot.feed.author)
            }
        )
        put(
            "episode",
            JsonObject().apply {
                val episode = snapshot.episode
                put("id", episode.id)
                put("title", episode.title)
                put("description", episode.description)
                put("linkUrl", episode.linkUrl)
                put("imageUrl", episode.imageUrl)
                put("author", episode.author)
                put("publishedAt", episode.publishedAt)
                put("durationSeconds", episode.durationSeconds)
                put("explicit", episode.explicit)
                put(
                    "enclosures",
                    JsonArray().apply {
                        episode.enclosures.forEach { enclosure ->
                            add(
                                JsonObject().apply {
                                    put("url", enclosure.url)
                                    put("mimeType", enclosure.mimeType)
                                    put("length", enclosure.length)
                                }
                            )
                        }
                    }
                )
            }
        )
    }

    fun fromJson(json: JsonObject): RssEpisodeSnapshot {
        if (json.getInt("version") != 1) throw IOException("Unsupported podcast metadata version")
        val feed = json.getObject("feed") ?: throw IOException("Missing podcast metadata")
        val episode = json.getObject("episode") ?: throw IOException("Missing episode metadata")
        val enclosures = episode.getArray("enclosures") ?: throw IOException("Missing media enclosures")
        if (enclosures.size !in 1..16) throw IOException("Invalid media enclosure count")
        return RssEpisodeSnapshot(
            RssFeedMetadata(
                required(feed, "url"),
                required(feed, "title"),
                required(feed, "description"),
                feed.getString("imageUrl"),
                feed.getString("websiteUrl"),
                feed.getString("author")
            ),
            RssEpisode(
                required(episode, "id"), required(episode, "title"), required(episode, "description"),
                episode.getString("linkUrl"), episode.getString("imageUrl"), episode.getString("author"),
                episode.getString("publishedAt"), episode.getLong("durationSeconds", -1),
                enclosures.map {
                    val value = it as? JsonObject ?: throw IOException("Invalid media enclosure")
                    RssEnclosure(required(value, "url"), required(value, "mimeType"), value.getLong("length", -1))
                },
                episode.getBoolean("explicit")
            )
        ).also(::validate)
    }

    private fun required(json: JsonObject, key: String): String = json.getString(key) ?: throw IOException("Missing podcast field: $key")

    private fun validate(snapshot: RssEpisodeSnapshot) {
        val feed = snapshot.feed
        val episode = snapshot.episode
        fun text(value: String?, maximum: Int) {
            if (value != null && value.length > maximum) throw IOException("Podcast metadata field is too long")
        }
        fun url(value: String?) {
            if (value == null) return
            text(value, 8192)
            val uri = try {
                URI(value)
            } catch (error: Exception) {
                throw IOException("Invalid podcast URL", error)
            }
            if (uri.scheme !in listOf("http", "https") || uri.host.isNullOrBlank() || uri.userInfo != null) {
                throw IOException("Invalid podcast URL")
            }
        }
        url(feed.url)
        url(feed.imageUrl)
        url(feed.websiteUrl)
        url(episode.imageUrl)
        url(episode.linkUrl)
        if (episode.id.isBlank()) throw IOException("Missing episode identity")
        text(episode.id, 8192)
        listOf(feed.title, feed.author, episode.title, episode.author).forEach { text(it, 4096) }
        listOf(feed.description, episode.description).forEach { text(it, 32768) }
        if (episode.durationSeconds < -1 || episode.enclosures.size !in 1..16) throw IOException("Invalid episode media")
        episode.publishedAt?.let {
            try {
                OffsetDateTime.parse(it)
            } catch (error: Exception) {
                throw IOException("Invalid episode date", error)
            }
        }
        episode.enclosures.forEach {
            url(it.url)
            text(it.mimeType, 128)
            if (it.length < -1) throw IOException("Invalid enclosure length")
        }
    }
}
