/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed.service

import java.time.OffsetDateTime
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.FeedEntity
import org.schabi.newpipe.database.feed.model.FeedLastUpdatedEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

internal data class FeedRefreshContext(
    val options: FeedFetchOptions,
    val policy: FeedFetchPolicy,
    val complete: Boolean,
    val tabs: Set<String>,
    val before: FeedCacheSnapshot?,
    val ticket: FeedRefreshTicket,
    val subscriptionService: Int,
    val subscriptionUrl: String?,
    val modeMask: Int
)

/** In-flight requests cannot replace a cache refreshed by a newer request, even in the same millisecond. */
internal class FeedRefreshTicket private constructor(private val key: Pair<String, Long>, private val generation: Long) {
    fun isCurrent(): Boolean = synchronized(generations) { generations[key] == generation }

    companion object {
        private val generations = linkedMapOf<Pair<String, Long>, Long>()
        private var next = 0L

        fun begin(profile: String, subscription: Long): FeedRefreshTicket = synchronized(generations) {
            val key = profile to subscription
            generations.remove(key)
            generations[key] = ++next
            while (generations.size > 1024) generations.remove(generations.keys.first())
            FeedRefreshTicket(key, next)
        }
    }
}

internal data class FeedCacheSnapshot(
    private val memberships: List<FeedEntity>,
    private val updates: List<FeedLastUpdatedEntity>
) {
    fun matches(database: AppDatabase, profile: String, subscription: Long, mode: Int): Boolean = this == capture(database, profile, subscription, mode)

    companion object {
        // Large pre-existing caches still refresh additively; an unbounded snapshot cannot authorize deletion.
        const val MAX_MEMBERSHIPS = 20_000

        fun capture(database: AppDatabase, profile: String, subscription: Long, mode: Int): FeedCacheSnapshot? = database.runInTransaction<FeedCacheSnapshot?> {
            val dao = database.feedDAO()
            val memberships = dao.getRefreshMemberships(profile, subscription, mode, MAX_MEMBERSHIPS + 1)
            if (memberships.size > MAX_MEMBERSHIPS) null else FeedCacheSnapshot(memberships, dao.getRefreshUpdates(profile, subscription, mode))
        }
    }
}

/** Plans and applies only inside the caller's Room transaction, before publishing notifications. */
internal object FeedCacheReplacement {
    fun plan(
        database: AppDatabase,
        profile: String,
        subscription: Long,
        mode: Int,
        refresh: FeedRefreshContext,
        selected: List<StreamInfoItem>,
        retention: OffsetDateTime
    ): List<Long> {
        check(database.inTransaction())
        if (!refresh.complete || refresh.modeMask != mode || !refresh.ticket.isCurrent() ||
            refresh.before?.matches(database, profile, subscription, mode) != true
        ) {
            return emptyList()
        }
        val cached = database.feedDAO().getRefreshStreams(profile, subscription, mode, FeedCacheSnapshot.MAX_MEMBERSHIPS + 1)
        if (cached.size > FeedCacheSnapshot.MAX_MEMBERSHIPS) return emptyList()
        val selectedIds = selected.filter { refresh.policy.withinRetention(it, retention) }.mapTo(hashSetOf(), FeedFetchPolicy::identity)
        val newest = (cached.map { it.toStreamInfoItem() } + selected).mapNotNull(FeedFetchPolicy::sourceDate).maxOrNull()
        return cached.filter { stream ->
            val item = stream.toStreamInfoItem()
            val date = FeedFetchPolicy.sourceDate(item)
            stream.serviceId == refresh.subscriptionService && date != null && !refresh.policy.isLiveOrUpcoming(item) && matchesTabs(stream, refresh.tabs) &&
                if (refresh.options.keepOlder) {
                    date.isBefore(retention) && newest?.isAfter(date) == true
                } else {
                    FeedFetchPolicy.identity(item) !in selectedIds
                }
        }.map { it.uid }
    }

    fun apply(database: AppDatabase, profile: String, subscription: Long, mode: Int, streamIds: List<Long>) {
        check(database.inTransaction())
        streamIds.chunked(256).forEach { database.feedDAO().unlinkRefreshStreams(profile, subscription, mode, it) }
    }

    private fun matchesTabs(stream: StreamEntity, tabs: Set<String>): Boolean {
        val category = stream.contentCategory
        if (category != null) {
            return when (category) {
                "TRACKS" -> ChannelTabs.TRACKS in tabs
                "PODCASTS" -> ChannelTabs.PODCASTS in tabs
                "COURSES" -> ChannelTabs.COURSES in tabs
                else -> false
            }
        }
        if (stream.isShortFormContent || stream.url.contains("/shorts/")) return ChannelTabs.SHORTS in tabs
        return when (stream.streamType) {
            StreamType.VIDEO_STREAM -> ChannelTabs.VIDEOS in tabs
            StreamType.AUDIO_STREAM -> ChannelTabs.TRACKS in tabs
            StreamType.POST_LIVE_STREAM, StreamType.POST_LIVE_AUDIO_STREAM -> ChannelTabs.LIVESTREAMS in tabs
            else -> false
        }
    }
}
