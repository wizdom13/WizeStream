/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.extractor.bulletComments.BulletCommentsInfoItem
import org.schabi.newpipe.extractor.bulletComments.BulletCommentsInfoItemsCollector
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.WatchDataCache
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper

/** Polls off the UI thread and delivers failures to the caller's bounded retry policy. */
class YoutubeLiveChatSession internal constructor(
    private val serviceId: Int,
    private val url: String,
    private val startTime: Long,
    private val request: (String, Long, Boolean) -> JsonObject
) {
    constructor(serviceId: Int, url: String, cache: WatchDataCache) : this(
        serviceId,
        url,
        when (url) {
            cache.currentUrl -> cache.startAt
            cache.lastCurrentUrl -> cache.lastStartAt
            else -> 0L
        },
        ::requestPage
    )

    private var executor: ScheduledExecutorService? = null
    private var future: ScheduledFuture<*>? = null
    private var live = true
    private var disabled = false
    private var continuation: String? = null
    private var initialContinuation: String? = null
    private var seekContinuation: String? = null
    private var currentPosition = 0L
    private var lastRequestedPosition = Long.MIN_VALUE
    private var generation = 0L
    private var failure: ParsingException? = null
    private val pending = ArrayList<YoutubeLiveChatParser.Message>()
    private val seen = linkedSetOf<String>()

    fun fetchPage(downloader: Downloader) = initialize(downloader.get(url).responseBody())

    internal fun initialize(html: String) {
        disconnect()
        val initial = YoutubeLiveChatParser.initial(html)
        synchronized(this) {
            live = initial.live
            continuation = initial.continuation
            initialContinuation = continuation
            seekContinuation = null
            disabled = continuation == null
            lastRequestedPosition = Long.MIN_VALUE
            failure = null
            pending.clear()
            seen.clear()
        }
    }

    @Synchronized
    fun start() {
        if (disabled || future?.isDone == false) return
        executor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "YoutubeChat").apply { isDaemon = true }
        }
        future = executor!!.scheduleAtFixedRate(::poll, 0, 1_000, TimeUnit.MILLISECONDS)
    }

    internal fun poll() {
        val snapshot = synchronized(this) {
            val token = continuation ?: return
            if (disabled || failure != null || (!live && lastRequestedPosition == currentPosition)) return
            Poll(token, currentPosition, live, generation)
        }
        try {
            val page = YoutubeLiveChatParser.page(
                request(snapshot.token, snapshot.position, snapshot.live),
                snapshot.live
            )
            synchronized(this) {
                if (generation != snapshot.generation) return
                continuation = page.continuation
                seekContinuation = page.seekContinuation ?: seekContinuation
                lastRequestedPosition = snapshot.position
                page.messages.forEach { message ->
                    val id = message.data.getString("id", "")
                    if (id.isEmpty() || seen.add(id)) pending += message
                }
                while (seen.size > MAX_SEEN_MESSAGES) seen.remove(seen.first())
                while (pending.size > MAX_PENDING_MESSAGES) pending.removeAt(0)
            }
        } catch (error: Exception) {
            synchronized(this) {
                if (generation == snapshot.generation) {
                    failure = ParsingException("Could not load YouTube chat messages", error)
                }
            }
        }
    }

    @Throws(ParsingException::class)
    fun messages(): List<BulletCommentsInfoItem> {
        val ready = synchronized(this) {
            failure?.let {
                failure = null
                throw it
            }
            pending.filter { live || it.offsetMillis <= currentPosition }.also { pending.removeAll(it.toSet()) }
        }
        val collector = BulletCommentsInfoItemsCollector(serviceId)
        ready.forEach {
            collector.commit(
                if (it.paid) {
                    YoutubeSuperChatInfoItemExtractor(it.data, startTime, it.offsetMillis)
                } else {
                    YoutubeBulletCommentsInfoItemExtractor(it.data, startTime, it.offsetMillis)
                }
            )
        }
        return collector.items
    }

    @Synchronized
    fun setCurrentPlayPosition(position: Long) {
        val safePosition = position.coerceAtLeast(0)
        if (!live && (safePosition < currentPosition || safePosition - currentPosition > SEEK_JUMP_MILLIS)) {
            generation++
            pending.clear()
            seen.clear()
            continuation = seekContinuation ?: initialContinuation
            lastRequestedPosition = Long.MIN_VALUE
        }
        currentPosition = safePosition
    }

    @Synchronized
    fun clearMappingState() = seen.clear()

    @Synchronized
    fun isDisabled(): Boolean = disabled

    @Synchronized
    fun disconnect() {
        generation++
        future?.cancel(true)
        executor?.shutdownNow()
        future = null
        executor = null
    }

    private data class Poll(val token: String, val position: Long, val live: Boolean, val generation: Long)

    companion object {
        private const val MAX_SEEN_MESSAGES = 4096
        private const val MAX_PENDING_MESSAGES = 2000
        private const val SEEK_JUMP_MILLIS = 5000L

        private fun requestPage(continuation: String, position: Long, live: Boolean): JsonObject {
            val body = JsonWriter.string(
                YoutubeParsingHelper.prepareDesktopJsonBuilder(Localization.DEFAULT, ContentCountry.DEFAULT)
                    .value("continuation", continuation)
                    .`object`("currentPlayerState")
                    .value("playerOffsetMs", position.toString())
                    .end().done()
            ).toByteArray(Charsets.UTF_8)
            return YoutubeParsingHelper.getJsonPostResponse(
                "live_chat/" + if (live) "get_live_chat" else "get_live_chat_replay",
                body,
                Localization.DEFAULT
            )
        }
    }
}
