/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.content.Context
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

/** All reads and writes are performed in the caller's Room transaction. */
internal class GroupProfileTransfer(
    private val context: Context,
    private val database: AppDatabase,
    private val sourceProfileId: String
) {
    private val groups = database.feedGroupDAO()
    private val subscriptions = database.subscriptionDAO()

    data class Plan(
        val source: FeedGroupEntity,
        val targetProfileId: String,
        val target: FeedGroupEntity?,
        val move: Boolean,
        val memberIds: Set<Long>,
        val exclusiveIds: Set<Long>,
        val newSubscriptionIds: Set<Long>,
        val playlistIds: Set<Long>
    ) {
        val removedGroup: FeedGroupEntity get() = if (move) source else requireNotNull(target)

        fun playlistConfirmation(context: Context): String? {
            if (playlistIds.isEmpty()) return null
            val message = if (move) {
                R.string.group_move_playlist_memberships_confirm
            } else {
                R.string.group_remove_playlist_memberships_confirm
            }
            return context.getString(message, playlistIds.size)
        }
    }

    class Rejected(message: String) : IllegalStateException(message)

    private fun reject(messageId: Int): Nothing = throw Rejected(context.getString(messageId))

    fun checkProfiles(targetProfileId: String) {
        if (ProfileManager.getActiveProfileId(context) != sourceProfileId ||
            KidsMode.requiresParentAccess(context) ||
            ProfileManager.getProfile(context, sourceProfileId) == null ||
            ProfileManager.getProfile(context, targetProfileId) == null ||
            ProfileManager.isProfileSyncTombstoned(context, sourceProfileId) ||
            ProfileManager.isProfileSyncTombstoned(context, targetProfileId)
        ) {
            reject(R.string.group_transfer_profile_unavailable)
        }
    }

    fun preview(groupId: Long, targetProfileId: String, move: Boolean): Plan {
        checkProfiles(targetProfileId)
        require(!move || targetProfileId != sourceProfileId)
        val source = groups.getGroupDirectForProfile(sourceProfileId, groupId)
            ?: reject(R.string.group_transfer_changed)
        val target = if (targetProfileId == sourceProfileId) {
            source
        } else {
            val matches = groups.getAllDirectForProfile(targetProfileId)
                .filter { it.name == source.name && it.icon == source.icon }
            if (matches.size > 1) reject(R.string.group_transfer_ambiguous)
            matches.singleOrNull()
        }
        val removed = if (move) source else target ?: reject(R.string.group_transfer_missing)
        val members = groups.getSubscriptionIdsForDirectForProfile(removed.profileId, removed.uid).toSet()
        val exclusive = members.filterTo(mutableSetOf()) { id ->
            groups.getGroupIdsForSubscriptionDirectForProfile(removed.profileId, id).all { it == removed.uid }
        }
        val newSubscriptions = if (move) {
            members.filterTo(mutableSetOf()) { id ->
                val subscription = requireNotNull(subscriptions.getSubscriptionForProfile(sourceProfileId, id))
                subscriptions.getSubscriptionDirectForProfile(
                    targetProfileId,
                    subscription.serviceId,
                    requireNotNull(subscription.url)
                ) == null
            }
        } else {
            emptySet()
        }
        val playlistIds = groups.getRemotePlaylistIdsForGroupForProfile(removed.profileId, removed.uid).toSet()
        return Plan(source, targetProfileId, target, move, members, exclusive, newSubscriptions, playlistIds)
    }

    fun remove(plan: Plan): List<SubscriptionEntity> {
        val group = plan.removedGroup
        val removed = plan.exclusiveIds.map { id ->
            requireNotNull(subscriptions.getSubscriptionForProfile(group.profileId, id))
        }
        check(groups.deleteForProfile(group.profileId, group.uid) == 1)
        removed.forEach(subscriptions::delete)
        return removed
    }
}
