/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed.service

import android.content.Context
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.io.IOException
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.CancellationException
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.RemotePlaylistFeedEntity
import org.schabi.newpipe.database.feed.model.RemotePlaylistFeedUpdatedEntity
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.PageContinuationIdentity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.local.history.ExtractionPrivacyScope
import org.schabi.newpipe.local.subscription.PodcastEpisodeStorage
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.util.ExtractorHelper
import org.schabi.newpipe.util.SavedServicePolicy

/** Refresh an explicit group's bookmarked playlists without treating them as channels. */
internal class RemotePlaylistGroupRefresh(
    private val context: Context,
    private val database: AppDatabase,
    private val profileId: String
) {
    private val dao = database.remotePlaylistFeedDAO()

    fun refresh(
        groupId: Long,
        scope: FeedScope,
        threshold: OffsetDateTime,
        cancelled: () -> Boolean,
        onError: (Throwable) -> Unit
    ): Completable {
        val privacy = ExtractionPrivacyScope.capture(context)
        return Completable.fromAction {
            if (privacy == null || privacy.profileId != profileId || groupId <= 0) return@fromAction
            fun current() = !Thread.currentThread().isInterrupted && !cancelled() && privacy.isCurrent(context)
            if (!current()) return@fromAction
            val available = ServiceList.all().mapTo(mutableSetOf()) { it.serviceId }
            for (playlist in dao.outdated(profileId, groupId, scope.serviceId, threshold)) {
                if (!current()) break
                val url = playlist.url ?: continue
                if (!SavedServicePolicy.canRefresh(playlist.serviceId, available, PluginManager.loadedProfileId, profileId)) continue
                if (!dao.belongsToGroup(profileId, groupId, playlist.uid, playlist.serviceId, url)) continue
                try {
                    PodcastEpisodeStorage.withProfile(profileId) {
                        val fetched = fetch(playlist, url, ::current)
                        if (current()) {
                            var committed = false
                            database.runInTransaction {
                                if (!current() || !dao.belongsToGroup(
                                        profileId,
                                        groupId,
                                        playlist.uid,
                                        playlist.serviceId,
                                        url
                                    )
                                ) {
                                    return@runInTransaction
                                }
                                val ids = fetched.items.chunked(100).flatMap { page ->
                                    database.streamDAO().upsertAll(page.map(::StreamEntity))
                                }.distinct()
                                val now = System.currentTimeMillis()
                                dao.insertItems(
                                    ids.mapIndexed { index, id ->
                                        RemotePlaylistFeedEntity(playlist.uid, id, now - index)
                                    }
                                )
                                if (fetched.complete) {
                                    if (ids.isEmpty()) {
                                        dao.deleteItems(playlist.uid)
                                    } else {
                                        dao.removeMissing(playlist.uid, ids)
                                    }
                                }
                                dao.trim(playlist.uid, MAX_ITEMS)
                                if (fetched.errors.isEmpty()) {
                                    dao.setUpdated(RemotePlaylistFeedUpdatedEntity(playlist.uid, OffsetDateTime.now(ZoneOffset.UTC)))
                                }
                                if (!current()) throw RetiredRefresh()
                                committed = true
                            }
                            if (committed) {
                                reportCurrentPlaylistErrors(fetched.errors, ::current, onError)
                            }
                        }
                    }
                } catch (_: RetiredRefresh) {
                    break
                } catch (_: CancellationException) {
                    break
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                } catch (e: Exception) {
                    if (current()) onError(e)
                }
            }
        }.subscribeOn(Schedulers.io())
    }

    private fun fetch(
        playlist: PlaylistRemoteEntity,
        url: String,
        current: () -> Boolean
    ): RemotePlaylistFetchResult<StreamInfoItem> {
        if (!current()) throw RetiredRefresh()
        val info = ExtractorHelper.getPlaylistInfo(playlist.serviceId, url, true).blockingGet()
        return collectRemotePlaylistPages(
            initial = RemotePlaylistRefreshPage(info.relatedItems, info.nextPage, info.errors),
            maxPages = MAX_PAGES,
            maxItems = MAX_ITEMS,
            current = current,
            identity = { item -> item.url.takeIf { it.isNotBlank() }?.let { item.serviceId to it } },
            valid = { Page.isValid(it) },
            continuationIdentity = PageContinuationIdentity::from,
            fetchNext = { next ->
                val page = ExtractorHelper.getMorePlaylistItems(playlist.serviceId, url, next).blockingGet()
                RemotePlaylistRefreshPage(page.items, page.nextPage, page.errors)
            }
        )
    }

    private class RetiredRefresh : RuntimeException()

    companion object {
        private const val MAX_PAGES = 5
        private const val MAX_ITEMS = 500
    }
}

internal data class RemotePlaylistRefreshPage<T, C : Any>(
    val items: List<T>,
    val next: C?,
    val errors: List<Throwable> = emptyList()
)

internal data class RemotePlaylistFetchResult<T>(
    val items: List<T>,
    val complete: Boolean,
    val errors: List<Throwable>
)

/** Do not deliver diagnostics from a refresh that has lost its owner. */
internal fun reportCurrentPlaylistErrors(errors: List<Throwable>, current: () -> Boolean, onError: (Throwable) -> Unit) {
    for (error in errors) {
        if (!current()) return
        onError(error)
    }
}

/** Preserve usable pages without treating a failed or capped refresh as a full snapshot. */
internal fun <T, C : Any, K : Any> collectRemotePlaylistPages(
    initial: RemotePlaylistRefreshPage<T, C>,
    maxPages: Int,
    maxItems: Int,
    current: () -> Boolean,
    identity: (T) -> K?,
    valid: (C) -> Boolean,
    continuationIdentity: (C) -> Any = { it },
    fetchNext: (C) -> RemotePlaylistRefreshPage<T, C>
): RemotePlaylistFetchResult<T> {
    if (!current()) return RemotePlaylistFetchResult(emptyList(), false, emptyList())
    val items = LinkedHashMap<K, T>()
    var omittedItems = false
    val errors = initial.errors.toMutableList()
    fun add(page: List<T>) {
        var identifiable = false
        for (item in page) {
            val key = identity(item) ?: continue
            identifiable = true
            if (items.containsKey(key)) continue
            if (items.size >= maxItems) {
                omittedItems = true
                break
            }
            items[key] = item
        }
        // An extractor can return placeholders for an entire page. Never let that
        // authorize deletion of cached membership or mark the playlist up to date.
        if (page.isNotEmpty() && !identifiable) {
            errors.add(IOException("Playlist page contained no identifiable streams"))
        }
    }
    add(initial.items)
    var next = initial.next
    var pages = 1
    val visited = mutableSetOf<Any>()
    while (current() && pages < maxPages && items.size < maxItems) {
        val continuation = next ?: break
        if (!valid(continuation)) break
        if (!visited.add(continuationIdentity(continuation))) {
            errors.add(IOException("Playlist continuation repeated"))
            break
        }
        val page = try {
            fetchNext(continuation)
        } catch (e: Exception) {
            // RxJava can wrap an interruption in a RuntimeException.
            val retired = generateSequence<Throwable>(e) { it.cause }
                .take(8)
                .firstOrNull { it is InterruptedException || it is CancellationException }
            if (retired != null) throw retired
            if (current()) errors.add(e)
            break
        }
        if (!current()) break
        add(page.items)
        errors.addAll(page.errors)
        next = page.next
        pages++
    }
    val complete = current() && next?.let(valid) != true &&
        !omittedItems && errors.isEmpty()
    return RemotePlaylistFetchResult(items.values.toList(), complete, errors)
}
