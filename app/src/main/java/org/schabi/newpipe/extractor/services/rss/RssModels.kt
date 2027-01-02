/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import java.io.Serializable
import java.util.concurrent.CancellationException

object RssLimits {
    const val DOCUMENT_BYTES = 20 * 1024 * 1024
    const val EPISODES = 5000
    const val BROWSE_PAGE_SIZE = 250
    const val ENCLOSURES = 16
    const val TITLE_LENGTH = 2048
    const val DESCRIPTION_LENGTH = 16 * 1024
    const val URL_LENGTH = 8192
    const val ID_LENGTH = 8192
    const val XML_DEPTH = 64
    const val OPML_BYTES = 2 * 1024 * 1024
    const val OPML_SUBSCRIPTIONS = 1000
}

data class RssFeedMetadata(
    val url: String,
    val title: String,
    val description: String,
    val imageUrl: String?,
    val websiteUrl: String?,
    val author: String?
) : Serializable

data class RssEnclosure(val url: String, val mimeType: String, val length: Long = -1) : Serializable

data class RssEpisode(
    val id: String,
    val title: String,
    val description: String,
    val linkUrl: String?,
    val imageUrl: String?,
    val author: String?,
    val publishedAt: String?,
    val durationSeconds: Long,
    val enclosures: List<RssEnclosure>,
    val explicit: Boolean = false
) : Serializable

data class RssFeed(val metadata: RssFeedMetadata, val episodes: List<RssEpisode>, val categories: List<String> = emptyList()) : Serializable

data class RssEpisodeSnapshot(val feed: RssFeedMetadata, val episode: RssEpisode) : Serializable

data class RssSubscription(val feedUrl: String, val title: String)

/** A handle belongs to the profile captured before extraction starts. */
interface RssEpisodeStore {
    fun load(feedUrl: String, episodeId: String): RssEpisodeSnapshot?

    fun save(feed: RssFeed)
}

fun interface RssEpisodeStoreFactory {
    fun capture(): RssEpisodeStore
}

/** Host injection keeps the extractor independent of Android and database implementation details. */
object RssEpisodeStorage {
    private val empty = object : RssEpisodeStore {
        override fun load(feedUrl: String, episodeId: String): RssEpisodeSnapshot? = null

        override fun save(feed: RssFeed) = Unit
    }

    @Volatile
    private var factory = RssEpisodeStoreFactory { empty }

    @JvmStatic
    @Synchronized
    fun setFactory(factory: RssEpisodeStoreFactory): RssEpisodeStoreFactory {
        val previous = this.factory
        this.factory = factory
        return previous
    }

    internal fun capture(): RssEpisodeStore = optional { factory.capture() } ?: empty

    internal fun <T> optional(operation: () -> T): T? = try {
        operation()
    } catch (error: Exception) {
        if (error is CancellationException || error is InterruptedException || Thread.currentThread().isInterrupted) throw error
        // Persistence is optional; a local storage problem must not disable public playback.
        null
    }
}
