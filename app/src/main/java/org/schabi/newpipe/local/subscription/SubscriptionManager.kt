package org.schabi.newpipe.local.subscription

import android.content.Context
import android.util.Log
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.feed.model.FeedGroupSubscriptionEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.subscription.NotificationMode
import org.schabi.newpipe.database.subscription.SubscriptionDAO
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelTabInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.local.feed.FeedAttention
import org.schabi.newpipe.local.feed.FeedDatabaseManager
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.local.feed.service.FeedUpdateInfo
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.sync.RoomSubscriptionSyncStore
import org.schabi.newpipe.util.ExtractorHelper
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.image.ImageStrategy

class SubscriptionManager @JvmOverloads constructor(
    context: Context,
    private val profileId: String = ProfileManager.getActiveProfileId(context)
) {
    private val appContext = context.applicationContext
    private val database = NewPipeDatabase.getInstance(context)
    private val subscriptionTable = database.subscriptionDAO()
    private val feedDatabaseManager = FeedDatabaseManager(context, profileId)
    private val currentScope = FeedScope.from(context)
    internal val currentYoutubeModeMask = currentScope.youtubeModeMask
    private val subscriptionSyncStore by lazy {
        RoomSubscriptionSyncStore.get(context)
    }

    fun subscriptionTable(): SubscriptionDAO = subscriptionTable
    fun subscriptions() = subscriptionTable.getAllForProfile(profileId)

    fun subscriptionCount(): Flowable<Int> = subscriptionTable.rowCountForProfile(profileId)
        .map { it.toInt() }
        .distinctUntilChanged()

    fun getSubscriptionById(subscriptionId: Long): SubscriptionEntity? {
        return subscriptionTable.getSubscriptionForProfile(profileId, subscriptionId)
    }

    fun getSubscriptionFlowable(
        serviceId: Int,
        url: String
    ): Flowable<List<SubscriptionEntity>> {
        return subscriptionTable.getSubscriptionFlowableForProfile(profileId, serviceId, url)
    }

    fun getSubscriptions(
        currentGroupId: Long = FeedGroupEntity.GROUP_ALL_ID,
        filterQuery: String = "",
        showOnlyUngrouped: Boolean = false
    ): Flowable<List<SubscriptionEntity>> = getSubscriptionsForScope(
        currentScope,
        currentGroupId,
        filterQuery,
        showOnlyUngrouped
    )

    fun getSubscriptionsForScope(
        scope: FeedScope,
        currentGroupId: Long = FeedGroupEntity.GROUP_ALL_ID,
        filterQuery: String = "",
        showOnlyUngrouped: Boolean = false
    ): Flowable<List<SubscriptionEntity>> {
        return when {
            filterQuery.isNotEmpty() -> {
                if (showOnlyUngrouped) {
                    subscriptionTable.getSubscriptionsOnlyUngroupedFilteredForProfile(
                        profileId,
                        currentGroupId,
                        filterQuery
                    )
                } else {
                    subscriptionTable.getSubscriptionsFilteredForProfile(profileId, filterQuery)
                }
            }

            showOnlyUngrouped ->
                subscriptionTable.getSubscriptionsOnlyUngroupedForProfile(
                    profileId,
                    currentGroupId
                )

            else -> subscriptionTable.getAllForProfile(profileId)
        }.map { subscriptions -> subscriptions.filter(scope::includes) }
    }

    fun upsertAll(infoList: List<Pair<ChannelInfo, ChannelTabInfo?>>) {
        // Keep subscription ids and feed foreign keys under the same write transaction.
        // Otherwise an unsubscribe can remove a parent after upsert but before its feed rows.
        val storedEntities = database.runInTransaction<List<SubscriptionEntity>> {
            val listEntities = infoList.map {
                val entity = SubscriptionEntity.from(it.first).apply {
                    profileId = this@SubscriptionManager.profileId
                }
                if (entity.serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID) {
                    entity.youtubeModeMask = currentYoutubeModeMask
                }
                subscriptionTable.getSubscriptionDirectForProfile(
                    profileId,
                    entity.serviceId,
                    requireNotNull(entity.url)
                )
                    ?.let { existing ->
                        entity.handle = entity.handle ?: existing.handle
                        entity.notificationMode = existing.notificationMode
                        entity.notificationKeywords = existing.notificationKeywords
                        entity.feedMuted = existing.feedMuted
                        entity.youtubeModeMask = existing.youtubeModeMask or
                            currentYoutubeModeMask
                    }
                entity
            }
            subscriptionTable.upsertAll(listEntities)
            infoList.forEachIndexed { index, info ->
                val streams = info.second?.relatedItems?.filterIsInstance<StreamInfoItem>()
                    ?: emptyList()
                feedDatabaseManager.upsertAll(
                    listEntities[index].uid,
                    streams,
                    if (listEntities[index].serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID) {
                        currentYoutubeModeMask
                    } else {
                        SubscriptionEntity.YOUTUBE_MODE_REGULAR
                    },
                    uploaderAvatarUrl = listEntities[index].avatarUrl
                )
            }
            listEntities
        }
        // Never publish a sync change for subscription/feed data that rolled back.
        storedEntities.forEach(::recordSubscriptionUpsert)
    }

    /**
     * Inserts imported subscriptions without replacing any existing local subscription data.
     *
     * @return the number of newly inserted subscriptions
     */
    fun insertImportedSubscriptions(entities: List<SubscriptionEntity>): Int {
        val insertedEntities = database.runInTransaction<List<SubscriptionEntity>> {
            check(ProfileManager.getProfile(appContext, profileId) != null) { "Import profile is unavailable" }
            entities.mapNotNull { entity ->
                entity.profileId = profileId
                if (entity.serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID) {
                    entity.youtubeModeMask = currentYoutubeModeMask
                }
                val uid = subscriptionTable.insertIgnore(entity)
                if (uid == -1L) {
                    null
                } else {
                    entity.uid = uid
                    entity
                }
            }
        }
        insertedEntities.forEach(::recordSubscriptionUpsert)
        return insertedEntities.size
    }

    fun updateChannelInfo(info: ChannelInfo): Completable {
        // Let Room schedule the write instead of running a blocking update in a query callback.
        // Updating only metadata also preserves concurrent notification and mode changes.
        return subscriptionTable.updateChannelInfoForProfile(
            profileId,
            info.serviceId,
            info.url,
            info.name,
            ImageStrategy.imageListToDbUrl(info.avatars),
            info.description,
            info.subscriberCount,
            info.handle
        )
    }

    fun updateNotificationMode(serviceId: Int, url: String, @NotificationMode mode: Int): Completable {
        return subscriptionTable().getSubscriptionForProfile(profileId, serviceId, url)
            .flatMapCompletable { entity ->
                updateNotificationSettings(
                    serviceId,
                    url,
                    mode,
                    entity.notificationKeywords
                )
            }
    }

    /** Change every subscription in one profile-scoped database transaction. */
    fun updateAllNotificationModes(@NotificationMode mode: Int): Completable = updateModes(mode, null)

    fun updateSelectedNotificationModes(ids: Set<Long>, @NotificationMode mode: Int): Completable {
        return if (ids.isEmpty()) Completable.complete() else updateModes(mode, ids.toSet())
    }

    private fun updateModes(@NotificationMode mode: Int, ids: Set<Long>?): Completable = Completable.fromAction {
        val store = subscriptionSyncStore
        val firstEnabled = changeNotificationModes(database, profileId, ids, mode, store::recordLocalUpserts)
        // Preserve the old baseline rule without waiting for every channel's network request
        // before allowing the user to interact with the updated subscriptions list.
        if (firstEnabled.isNotEmpty()) {
            Completable.concat(firstEnabled.map(::rememberAllStreams))
                .subscribeOn(Schedulers.io())
                .subscribe({}, { error -> Log.e(TAG, "Could not prime subscription notifications", error) })
        }
    }

    fun updateNotificationSettings(
        serviceId: Int,
        url: String,
        @NotificationMode mode: Int,
        keywords: String
    ): Completable {
        return Completable.defer {
            var firstEnabled = false
            val entity = database.runInTransaction<SubscriptionEntity?> {
                val current = subscriptionTable.getSubscriptionDirectForProfile(profileId, serviceId, url)
                    ?: return@runInTransaction null
                firstEnabled = current.notificationMode == NotificationMode.DISABLED &&
                    mode != NotificationMode.DISABLED
                subscriptionTable.setNotificationSettingsForProfile(profileId, current.uid, mode, keywords)
                current.apply {
                    notificationMode = mode
                    notificationKeywords = keywords
                }
            } ?: return@defer Completable.complete()
            recordSubscriptionUpsert(entity)
            if (firstEnabled) {
                // Notifications have just been enabled, mark all streams as "old".
                rememberAllStreams(entity)
            } else {
                Completable.complete()
            }
        }.subscribeOn(Schedulers.io())
    }

    /** Local-only state: do not publish a subscription-sync change or alter alert preferences. */
    fun setFeedMuted(subscriptionIds: List<Long>, muted: Boolean): Completable = Completable.fromAction {
        database.runInTransaction {
            // Stay below the bind limit on older Android SQLite versions, even for a large library.
            subscriptionIds.distinct().chunked(900).forEach { ids ->
                subscriptionTable.setFeedMutedForProfile(profileId, ids, muted)
            }
        }
    }.subscribeOn(Schedulers.io()).observeOn(AndroidSchedulers.mainThread())

    fun updateFromInfo(info: FeedUpdateInfo) {
        val subscriptionEntity =
            subscriptionTable.getSubscriptionForProfile(profileId, info.uid)
                ?: return

        subscriptionEntity.name = info.name
        info.handle?.let { subscriptionEntity.handle = it }

        // some services do not provide an avatar URL
        info.avatarUrl?.let { subscriptionEntity.avatarUrl = it }

        // these two fields are null if the feed info was fetched using the fast feed method
        info.description?.let { subscriptionEntity.description = it }
        info.subscriberCount?.let { subscriptionEntity.subscriberCount = it }

        subscriptionTable.update(subscriptionEntity)
    }

    /** Unsubscribes from the current service mode; other YouTube/Music memberships remain. */
    fun deleteSubscription(serviceId: Int, url: String): Completable = deleteSubscription(serviceId, url, currentYoutubeModeMask)

    internal fun removeYoutubeMode(url: String, mode: Int): Completable {
        require(mode == SubscriptionEntity.YOUTUBE_MODE_REGULAR || mode == SubscriptionEntity.YOUTUBE_MODE_MUSIC)
        return deleteSubscription(SubscriptionEntity.YOUTUBE_SERVICE_ID, url, mode)
    }

    private fun deleteSubscription(serviceId: Int, url: String, mode: Int): Completable {
        return Completable.fromCallable {
            var updatedSubscription: SubscriptionEntity? = null
            var removedId: Long? = null
            database.runInTransaction {
                val existing = subscriptionTable.getSubscriptionDirectForProfile(
                    profileId,
                    serviceId,
                    url
                )
                    ?: return@runInTransaction
                if (serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID) {
                    if (existing.youtubeModeMask and mode == 0) return@runInTransaction
                    val remainingModes = existing.youtubeModeMask and mode.inv()
                    if (remainingModes != 0) {
                        existing.youtubeModeMask = remainingModes
                        subscriptionTable.update(existing)
                        updatedSubscription = existing
                        return@runInTransaction
                    }
                }
                if (subscriptionTable.deleteSubscriptionForProfile(profileId, serviceId, url) > 0) {
                    removedId = existing.uid
                }
            }
            updatedSubscription?.let(::recordSubscriptionUpsert)
            removedId?.let {
                FeedAttention(appContext, profileId).record(it, SubscriptionEntity.YOUTUBE_MODE_ALL, null)
                recordSubscriptionDelete(serviceId, url)
            }
            removedId != null
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
    }

    /** Removes a channel from the whole profile library, including all YouTube modes. */
    fun deleteLibrarySubscription(serviceId: Int, url: String): Completable = deleteLibrarySubscriptions {
        listOfNotNull(subscriptionTable.getSubscriptionDirectForProfile(profileId, serviceId, url))
    }

    /** Removes selected library entries, including all YouTube modes, in this profile only. */
    fun deleteSubscriptions(subscriptionIds: Collection<Long>): Completable {
        val selectedIds = subscriptionIds.toSet()
        return deleteLibrarySubscriptions {
            selectedIds.mapNotNull { subscriptionTable.getSubscriptionForProfile(profileId, it) }
        }
    }

    private fun deleteLibrarySubscriptions(findSubscriptions: () -> List<SubscriptionEntity>): Completable {
        return Completable.fromAction {
            val deleted = database.runInTransaction<List<SubscriptionEntity>> {
                findSubscriptions().also { entities -> entities.forEach(subscriptionTable::delete) }
            }
            val attention = FeedAttention(appContext, profileId)
            deleted.forEach { entity ->
                attention.record(entity.uid, SubscriptionEntity.YOUTUBE_MODE_ALL, null)
                entity.url?.let { recordSubscriptionDelete(entity.serviceId, it) }
            }
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
    }

    fun insertSubscription(subscriptionEntity: SubscriptionEntity) {
        insertSubscriptionAndReturn(subscriptionEntity)
    }

    fun insertSubscriptionAndReturn(subscriptionEntity: SubscriptionEntity): SubscriptionEntity {
        val storedEntity = database.runInTransaction<SubscriptionEntity> {
            if (subscriptionEntity.serviceId == ServiceList.Podcasts.serviceId) {
                check(ProfileManager.getProfile(appContext, profileId) != null) { "Podcast profile is unavailable" }
            }
            val url = requireNotNull(subscriptionEntity.url)
            subscriptionEntity.profileId = profileId
            val existing = subscriptionTable.getSubscriptionDirectForProfile(
                profileId,
                subscriptionEntity.serviceId,
                url
            )
            if (existing == null) {
                if (subscriptionEntity.serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID) {
                    subscriptionEntity.youtubeModeMask = currentYoutubeModeMask
                }
                subscriptionEntity.uid = subscriptionTable.insert(subscriptionEntity)
                subscriptionEntity
            } else {
                existing.name = subscriptionEntity.name
                existing.avatarUrl = subscriptionEntity.avatarUrl
                existing.subscriberCount = subscriptionEntity.subscriberCount
                existing.description = subscriptionEntity.description
                if (existing.serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID) {
                    existing.youtubeModeMask =
                        existing.youtubeModeMask or currentYoutubeModeMask
                }
                subscriptionTable.update(existing)
                existing
            }
        }
        recordSubscriptionUpsert(storedEntity)
        return storedEntity
    }

    /** Copies a group's memberships atomically, retaining existing destination subscriptions. */
    fun copyGroupToProfile(groupId: Long, targetProfileId: String): Long {
        require(targetProfileId.isNotBlank() && targetProfileId != profileId)
        val changedSubscriptions = mutableListOf<SubscriptionEntity>()
        val copiedGroupId = database.runInTransaction<Long> {
            copyGroupInTransaction(groupId, targetProfileId, changedSubscriptions)
        }
        changedSubscriptions.forEach(::recordSubscriptionUpsert)
        return copiedGroupId
    }

    private fun copyGroupInTransaction(
        groupId: Long,
        targetProfileId: String,
        changedSubscriptions: MutableList<SubscriptionEntity>
    ): Long {
        val groups = database.feedGroupDAO()
        val source = requireNotNull(groups.getGroupDirectForProfile(profileId, groupId)) {
            "The channel group no longer exists in this profile"
        }
        val target = groups.getAllDirectForProfile(targetProfileId)
            .firstOrNull { it.name == source.name && it.icon == source.icon }
        val targetId = target?.uid ?: groups.insert(
            source.copy(uid = 0, profileId = targetProfileId)
        )
        val memberships = groups.getSubscriptionIdsForDirectForProfile(profileId, groupId)
            .mapNotNull { subscriptionTable.getSubscriptionForProfile(profileId, it) }
            .map { sourceSubscription ->
                val existing = subscriptionTable.getSubscriptionDirectForProfile(
                    targetProfileId,
                    sourceSubscription.serviceId,
                    requireNotNull(sourceSubscription.url)
                )
                val subscription = if (existing == null) {
                    sourceSubscription.copy(
                        uid = 0,
                        profileId = targetProfileId,
                        notificationMode = 0,
                        notificationKeywords = "",
                        feedMuted = false
                    ).also {
                        it.uid = subscriptionTable.insert(it)
                        changedSubscriptions += it
                    }
                } else {
                    if (existing.serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID) {
                        val combinedModes = existing.youtubeModeMask or sourceSubscription.youtubeModeMask
                        if (combinedModes != existing.youtubeModeMask) {
                            existing.youtubeModeMask = combinedModes
                            subscriptionTable.update(existing)
                            changedSubscriptions += existing
                        }
                    }
                    existing
                }
                FeedGroupSubscriptionEntity(targetId, subscription.uid)
            }
        groups.insertSubscriptionsToGroup(memberships)
        val playlistDao = database.playlistRemoteDAO()
        val importedPlaylists = groups.getRemotePlaylistsForGroupDirectForProfile(profileId, groupId)
            .map { playlist ->
                val url = requireNotNull(playlist.url).also { require(it.isNotBlank()) }
                playlistDao.getPlaylistIdForProfile(targetProfileId, playlist.serviceId.toLong(), url)
                    ?: playlistDao.insert(playlist.copy(uid = 0, profileId = targetProfileId, displayIndex = -1))
            }
        val existingPlaylists = groups.getRemotePlaylistIdsForGroupForProfile(targetProfileId, targetId)
        check(groups.updateRemotePlaylistsForGroupForProfile(targetProfileId, targetId, existingPlaylists + importedPlaylists))
        return targetId
    }

    internal fun previewGroupTransfer(
        groupId: Long,
        targetProfileId: String,
        move: Boolean
    ): GroupProfileTransfer.Plan = database.runInTransaction<GroupProfileTransfer.Plan> {
        GroupProfileTransfer(appContext, database, profileId).preview(groupId, targetProfileId, move)
    }

    /** Revalidate the confirmed plan and perform both halves of a move in the same transaction. */
    internal fun applyGroupTransfer(plan: GroupProfileTransfer.Plan) {
        val transfer = GroupProfileTransfer(appContext, database, profileId)
        val changedSubscriptions = mutableListOf<SubscriptionEntity>()
        val removed = database.runInTransaction<List<SubscriptionEntity>> {
            val current = transfer.preview(plan.source.uid, plan.targetProfileId, plan.move)
            if (current != plan) {
                throw GroupProfileTransfer.Rejected(appContext.getString(R.string.group_transfer_changed))
            }
            if (plan.move) {
                copyGroupInTransaction(plan.source.uid, plan.targetProfileId, changedSubscriptions)
            }
            transfer.remove(plan).also { transfer.checkProfiles(plan.targetProfileId) }
        }
        changedSubscriptions.forEach(::recordSubscriptionUpsert)
        removed.forEach { entity ->
            entity.url?.let { recordSubscriptionDelete(entity.serviceId, it, entity.profileId) }
        }
        GroupColorPreferences(appContext, plan.removedGroup.profileId).forget(plan.removedGroup.uid)
    }

    fun deleteSubscription(subscriptionEntity: SubscriptionEntity) {
        subscriptionEntity.url?.let { url ->
            deleteSubscription(subscriptionEntity.serviceId, url).blockingAwait()
        }
    }

    fun isSubscribedInCurrentMode(subscriptionEntity: SubscriptionEntity): Boolean {
        return subscriptionEntity.serviceId != SubscriptionEntity.YOUTUBE_SERVICE_ID ||
            subscriptionEntity.youtubeModeMask and currentYoutubeModeMask != 0
    }

    /**
     * Fetches the list of videos for the provided channel and saves them in the database, so that
     * they will be considered as "old"/"already seen" streams and the user will never be notified
     * about any one of them.
     */
    private fun rememberAllStreams(subscription: SubscriptionEntity): Completable {
        return ExtractorHelper.getChannelInfo(subscription.serviceId, subscription.url, false)
            .flatMap { info ->
                ExtractorHelper.getChannelTab(subscription.serviceId, info.tabs.first(), false)
            }
            .map { channel -> channel.relatedItems.filterIsInstance<StreamInfoItem>().map { stream -> StreamEntity(stream) } }
            .flatMapCompletable { entities ->
                Completable.fromAction {
                    database.streamDAO().upsertAll(entities)
                }
            }.onErrorComplete()
    }

    private fun recordSubscriptionUpsert(subscription: SubscriptionEntity) {
        try {
            subscriptionSyncStore.recordLocalUpsert(subscription)
        } catch (error: Exception) {
            Log.e(TAG, "Could not journal a subscription addition", error)
        }
    }

    private fun recordSubscriptionDelete(serviceId: Int, url: String, ownerProfileId: String = profileId) {
        try {
            subscriptionSyncStore.recordLocalDelete(ownerProfileId, serviceId, url)
        } catch (error: Exception) {
            Log.e(TAG, "Could not journal a subscription deletion", error)
        }
    }

    companion object {
        private const val TAG = "SubscriptionManager"
    }
}

internal fun SubscriptionEntity.hasNotificationIdentity(): Boolean = serviceId >= 0 &&
    !url.isNullOrBlank() && url.orEmpty().length <= org.schabi.newpipe.sync.MAX_SUBSCRIPTION_URL_LENGTH

/** Commit the exact selected rows and their sync records under one Room writer lock. */
internal fun changeNotificationModes(
    database: org.schabi.newpipe.database.AppDatabase,
    profileId: String,
    ids: Set<Long>?,
    @NotificationMode mode: Int,
    journal: (List<SubscriptionEntity>) -> Unit
): List<SubscriptionEntity> = database.runInTransaction<List<SubscriptionEntity>> {
    val dao = database.subscriptionDAO()
    val changed = dao.getAllDirectForProfile(profileId).filter {
        it.notificationMode != mode && (ids == null || it.uid in ids) && it.hasNotificationIdentity()
    }
    val firstEnabled = changed.filter { it.notificationMode == NotificationMode.DISABLED && mode != NotificationMode.DISABLED }
    changed.map { it.uid }.chunked(900).forEach { batch ->
        dao.setSelectedNotificationMode(profileId, batch, mode)
    }
    if (changed.isNotEmpty()) {
        changed.forEach { it.notificationMode = mode }
        journal(changed)
    }
    firstEnabled
}
