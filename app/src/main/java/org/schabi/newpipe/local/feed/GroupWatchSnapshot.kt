/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.GroupWatchCandidate

/**
 * A confirmation preview freezes the exact cached IDs, not a live query or a displayed page.
 * Both capture and revalidation must run on a worker. The eventual write must additionally
 * check the active profile, incognito, history settings and database ownership in its transaction.
 */
internal class GroupWatchSnapshot private constructor(
    val profileId: String,
    val groupId: Long,
    val scope: FeedScope,
    val cutoffMillis: Long,
    val candidates: List<GroupWatchCandidate>
) {
    val count: Int get() = candidates.size
    val markableCount: Int get() = candidates.count { isMarkableDuration(it.durationSeconds) }
    val unresolvedCount: Int get() = count - markableCount

    /**
     * Never expand the preview with newly discovered items. Recheck membership and watched
     * state, and hydrate no more than one bounded chunk at a time.
     *
     * Call inside the same transaction as the eventual writes, before changing any row.
     */
    fun revalidate(database: AppDatabase): List<GroupWatchCandidate> {
        val dao = database.feedDAO()
        return candidates.chunked(QUERY_CHUNK_SIZE).flatMap { batch ->
            dao.getGroupWatchCandidates(
                profileId,
                groupId,
                cutoffMillis,
                scope.serviceId,
                scope.youtubeModeMask,
                restrictIds = true,
                streamIds = batch.map { it.streamId }
            )
        }
    }

    companion object {
        private const val QUERY_CHUNK_SIZE = 400

        fun isMarkableDuration(seconds: Long): Boolean = seconds in 1..(Long.MAX_VALUE / 3000)

        fun capture(
            database: AppDatabase,
            profileId: String,
            groupId: Long,
            scope: FeedScope,
            cutoffMillis: Long
        ): GroupWatchSnapshot {
            require(groupId > 0) { "A named subscription group is required" }
            val candidates = database.feedDAO().getGroupWatchCandidates(
                profileId,
                groupId,
                cutoffMillis,
                scope.serviceId,
                scope.youtubeModeMask
            )
            return GroupWatchSnapshot(profileId, groupId, scope, cutoffMillis, candidates)
        }
    }
}
