/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.shareIn
import org.schabi.newpipe.extractor.bulletComments.BulletCommentsInfoItem

/**
 * A feed belongs to its active collectors (including explicit chat recording).
 * Never evict a live subscription to make room for another source.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class LiveChatFeedRegistry(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val observe: (Int, String) -> Flow<Result<List<BulletCommentsInfoItem>>>
) {
    private data class Key(val serviceId: Int, val url: String)

    private class Feed(
        val scope: CoroutineScope,
        val retries: MutableStateFlow<Int>,
        val messages: SharedFlow<Result<List<BulletCommentsInfoItem>>>
    ) {
        var collectors = 0
    }

    private val feeds = mutableMapOf<Key, Feed>()

    fun messages(serviceId: Int, url: String): Flow<Result<List<BulletCommentsInfoItem>>> = flow {
        val key = Key(serviceId, url)
        val feed = acquire(key)
        try {
            emitAll(feed.messages)
        } finally {
            release(key, feed)
        }
    }

    @Synchronized
    fun retry(serviceId: Int, url: String) {
        feeds[Key(serviceId, url)]?.retries?.let { it.value += 1 }
    }

    @Synchronized
    internal fun activeSourceCount(): Int = feeds.size

    @Synchronized
    private fun acquire(key: Key): Feed {
        val feed = feeds.getOrPut(key) {
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val retries = MutableStateFlow(0)
            Feed(
                scope,
                retries,
                retries.flatMapLatest {
                    flow { emitAll(observe(key.serviceId, key.url)) }.catch { error ->
                        if (error is CancellationException || error !is Exception) throw error
                        emit(Result.failure(error))
                    }
                }
                    .shareIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0), replay = 0)
            )
        }
        feed.collectors++
        return feed
    }

    @Synchronized
    private fun release(key: Key, feed: Feed) {
        check(feed.collectors > 0)
        feed.collectors--
        if (feed.collectors == 0 && feeds[key] === feed) {
            feeds.remove(key)
            feed.scope.cancel()
        }
    }
}
