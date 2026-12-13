/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed.service

import android.content.Context
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.time.OffsetDateTime
import java.time.ZoneOffset
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.RemotePlaylistFeedEntity
import org.schabi.newpipe.database.feed.model.RemotePlaylistFeedUpdatedEntity
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.Page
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
            fun current() = !cancelled() && privacy.isCurrent(context)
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
                            }
                            fetched.errors.forEach(onError)
                        }
                    }
                } catch (_: RetiredRefresh) {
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

    private data class Fetched(val items: List<StreamInfoItem>, val complete: Boolean, val errors: List<Throwable>)

    private fun fetch(playlist: PlaylistRemoteEntity, url: String, current: () -> Boolean): Fetched {
        val info = ExtractorHelper.getPlaylistInfo(playlist.serviceId, url, true).blockingGet()
        val items = LinkedHashMap<Pair<Int, String>, StreamInfoItem>()
        fun add(page: List<StreamInfoItem>) {
            page.forEach { item ->
                if (items.size < MAX_ITEMS && item.url.isNotBlank()) items.putIfAbsent(item.serviceId to item.url, item)
            }
        }
        add(info.relatedItems)
        val errors = info.errors.toMutableList()
        var next = info.nextPage
        var pages = 1
        while (current() && Page.isValid(next) && pages < MAX_PAGES && items.size < MAX_ITEMS) {
            val page = ExtractorHelper.getMorePlaylistItems(playlist.serviceId, url, next).blockingGet()
            add(page.items)
            errors.addAll(page.errors)
            next = page.nextPage
            pages++
        }
        // A capped or failed extraction may not remove previously cached entries.
        return Fetched(items.values.toList(), current() && !Page.isValid(next) && items.size < MAX_ITEMS && errors.isEmpty(), errors)
    }

    private class RetiredRefresh : RuntimeException()

    companion object {
        private const val MAX_PAGES = 5
        private const val MAX_ITEMS = 500
    }
}
