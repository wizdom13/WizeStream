package org.schabi.newpipe.local.feed.service

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Notification
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.functions.Consumer
import io.reactivex.rxjava3.functions.Function
import io.reactivex.rxjava3.processors.BehaviorProcessor
import io.reactivex.rxjava3.processors.PublishProcessor
import io.reactivex.rxjava3.schedulers.Schedulers
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.stream.StreamUploadDate
import org.schabi.newpipe.database.subscription.NotificationMode
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.Info
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.feed.FeedExtractor
import org.schabi.newpipe.extractor.feed.FeedInfo
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.ktx.getStringSafe
import org.schabi.newpipe.local.feed.FeedAttention
import org.schabi.newpipe.local.feed.FeedDatabaseManager
import org.schabi.newpipe.local.feed.FeedFailureReason
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.local.feed.archive.withFeedArchive
import org.schabi.newpipe.local.subscription.PodcastEpisodeStorage
import org.schabi.newpipe.local.subscription.SubscriptionManager
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ChannelTabHelper
import org.schabi.newpipe.util.ExtractorHelper.getChannelInfo
import org.schabi.newpipe.util.ExtractorHelper.getChannelTab
import org.schabi.newpipe.util.ExtractorHelper.getMoreChannelTabItems
import org.schabi.newpipe.util.SavedServicePolicy

class FeedLoadManager @JvmOverloads constructor(
    private val context: Context,
    private val profileId: String = ProfileManager.getActiveProfileId(context),
    private val notificationRecorder: ((AppDatabase, FeedUpdateInfo, SubscriptionEntity) -> (() -> Unit)?)? = null
) {

    private val subscriptionManager = SubscriptionManager(context, profileId)
    private val feedDatabaseManager = FeedDatabaseManager(context, profileId)
    private val fetchOptions = FeedFetchOptions.read(context)

    private val notificationUpdater = PublishProcessor.create<String>()
    private val currentProgress = AtomicInteger(-1)
    private val maxProgress = AtomicInteger(-1)

    @Volatile
    private var currentUpdateDescription = ""
    private val cancelSignal = AtomicBoolean()
    private val cancelNotifier = BehaviorProcessor.createDefault(false)
    private val feedResultsHolder = FeedResultsHolder()
    private var feedScope: FeedScope? = null
    internal var upcomingRequested: Boolean? = null

    val notification: Flowable<FeedLoadState> = notificationUpdater.map { description ->
        FeedLoadState(description, maxProgress.get(), currentProgress.get())
    }

    /**
     * Refresh the one subscription the user explicitly selected, even when its feed is muted.
     * The saved identity and modes are checked again before fetching and committing. A removed
     * or changed subscription produces an OnComplete notification without changing the feed.
     * This operation bypasses the aggregate refresh threshold and never publishes group events.
     */
    fun startLoadingSubscription(request: ChannelFeedRefreshRequest): Single<List<Notification<FeedUpdateInfo>>> {
        feedScope = null
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val results = Flowable.fromCallable<Notification<FeedUpdateInfo>> {
            currentProgress.set(0)
            maxProgress.set(1)
            val subscription = subscriptionManager.getSubscriptionById(request.subscriptionId)
            if (subscription == null || !canRefreshSubscription(subscription, request)) {
                Notification.createOnComplete()
            } else {
                currentUpdateDescription = subscription.name.orEmpty()
                notificationUpdater.onNext(currentUpdateDescription)
                loadStreams(
                    createFeedLoadRequest(
                        subscription,
                        request.retryMask == null && preferences.getBoolean(context.getString(R.string.feed_use_dedicated_fetch_method_key), false)
                    ),
                    preferences,
                    request
                )
            }
        }
        return storeResults(results, manualRequest = request)
    }

    /**
     * Start checking for new streams of a subscription group.
     * @param groupId The ID of the subscription group to load. When using
     * [FeedGroupEntity.GROUP_ALL_ID], all subscriptions are loaded. When using
     * [GROUP_NOTIFICATION_ENABLED], only subscriptions with enabled notifications for new streams
     * are loaded. [FeedGroupEntity.GROUP_UNGROUPED_ID] loads subscriptions without a group.
     * Using an id of a group created by the user results in that specific group to be loaded.
     * @param ignoreOutdatedThreshold When `false`, only subscriptions which have not been updated
     * within the `feed_update_threshold` are checked for updates. This threshold can be set by
     * the user in the app settings. Muted subscriptions are skipped even when `true`.
     */
    fun startLoading(
        groupId: Long = FeedGroupEntity.GROUP_ALL_ID,
        ignoreOutdatedThreshold: Boolean = false,
        scope: FeedScope? = null,
        onlySubscriptions: Set<Long>? = null
    ): Single<List<Notification<FeedUpdateInfo>>> {
        feedScope = scope
        val defaultSharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val useFeedExtractor = defaultSharedPreferences.getBoolean(
            context.getString(R.string.feed_use_dedicated_fetch_method_key),
            false
        )

        val outdatedThreshold = if (ignoreOutdatedThreshold) {
            OffsetDateTime.now(ZoneOffset.UTC)
        } else {
            val thresholdOutdatedSeconds = defaultSharedPreferences.getStringSafe(
                context.getString(R.string.feed_update_threshold_key),
                context.getString(R.string.feed_update_threshold_default_value)
            ).toInt()
            OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(thresholdOutdatedSeconds.toLong())
        }

        /**
         * subscriptions which have not been updated within the feed updated threshold
         */
        val outdatedSubscriptions = when {
            groupId == GROUP_NOTIFICATION_ENABLED ->
                feedDatabaseManager.outdatedSubscriptionsWithNotificationModes(
                    outdatedThreshold,
                    listOf(NotificationMode.ENABLED, NotificationMode.KEYWORDS_ONLY)
                )

            scope == null && groupId == FeedGroupEntity.GROUP_ALL_ID ->
                feedDatabaseManager.outdatedSubscriptions(outdatedThreshold)

            scope == null ->
                feedDatabaseManager.outdatedSubscriptionsForGroup(groupId, outdatedThreshold)

            groupId == FeedGroupEntity.GROUP_ALL_ID ->
                feedDatabaseManager.outdatedSubscriptionsForScope(scope, outdatedThreshold)

            else ->
                feedDatabaseManager.outdatedSubscriptionsForGroupAndScope(
                    groupId,
                    scope,
                    outdatedThreshold
                )
        }

        return outdatedSubscriptions
            .take(1)
            .map { subscriptions ->
                val availableServices = ServiceList.all().mapTo(mutableSetOf()) { it.serviceId }
                subscriptions.filter {
                    !it.feedMuted && (onlySubscriptions == null || it.uid in onlySubscriptions) &&
                        SavedServicePolicy.canRefresh(
                            it.serviceId,
                            availableServices,
                            PluginManager.loadedProfileId,
                            profileId
                        )
                }
            }
            .doOnNext {
                currentProgress.set(0)
                maxProgress.set(it.size)
            }
            .filter { it.isNotEmpty() }
            .observeOn(AndroidSchedulers.mainThread())
            .doOnNext {
                notificationUpdater.onNext("")
                broadcastProgress()
            }
            .observeOn(Schedulers.io())
            // Randomize user subscription ordering to attempt to resist fingerprinting
            .flatMap { subscriptions ->
                // A podcast extractor retains the parsed feed. Construct it inside its worker
                // so the batch cannot hold every completed show's episode metadata.
                val (podcasts, others) = subscriptions.shuffled().partition { it.serviceId == ServiceList.Podcasts.serviceId }
                val requests = others.map { subscription ->
                    createFeedLoadRequest(subscription, useFeedExtractor)
                }
                val (dedicatedFeedRequests, fullExtractionRequests) = requests.partition {
                    !it.supplementUpcoming && (it.feedExtractor != null || it.feedExtractorError != null)
                }

                Flowable.merge(
                    loadRequests(
                        podcasts,
                        FeedExtractionPlanner.podcastParallelism(Runtime.getRuntime().maxMemory()),
                        defaultSharedPreferences
                    ) { createFeedLoadRequest(it, useFeedExtractor) },
                    loadRequests(
                        dedicatedFeedRequests,
                        FeedExtractionPlanner.DEDICATED_FEED_PARALLELISM,
                        defaultSharedPreferences
                    ) { it },
                    loadFullExtractionRequests(
                        fullExtractionRequests,
                        defaultSharedPreferences
                    )
                )
            }
            // Manual UI refreshes consume progress events and database updates, not this result
            // list. Workers requesting specific subscriptions still need the returned streams.
            .let {
                val playlists = if (scope != null && groupId > 0 && onlySubscriptions == null) {
                    RemotePlaylistGroupRefresh(context, feedDatabaseManager.database(), profileId).refresh(
                        groupId,
                        scope,
                        outdatedThreshold,
                        cancelSignal::get,
                        feedResultsHolder::addError
                    )
                } else {
                    Completable.complete()
                }
                storeResults(it, retainResults = onlySubscriptions != null || scope == null, additionalRefresh = playlists)
            }
    }

    /** Serialized persistence shared by manual and scheduled refreshes. */
    internal fun storeResults(
        results: Flowable<Notification<FeedUpdateInfo>>,
        retainResults: Boolean = true,
        manualRequest: ChannelFeedRefreshRequest? = null,
        additionalRefresh: Completable = Completable.complete()
    ): Single<List<Notification<FeedUpdateInfo>>> {
        val persistedResults = results
            .filter { !cancelSignal.get() }
            .observeOn(Schedulers.io())
            // Persist each completed channel before announcing progress. Slow or failed
            // channels must not hold back content already retrieved from other channels.
            .map(DatabaseWriter(manualRequest))
            .doOnNext(NotificationConsumer())
            .subscribeOn(Schedulers.io())

        val completion = if (retainResults) {
            persistedResults.toList()
        } else {
            // A manual refresh only needs completion. Do not retain every channel result and its
            // stream list for the entire refresh, especially on low-memory Android TV devices.
            persistedResults.ignoreElements().andThen(Single.just(emptyList()))
        }

        return completion
            .flatMap { results -> additionalRefresh.andThen(postProcessFeed(cleanUp = manualRequest == null)).toSingleDefault(results) }
            .doOnError { cancel() }
            .doOnDispose(::cancel)
    }

    fun cancel() {
        synchronized(cancelSignal) {
            cancelSignal.set(true)
        }
        cancelNotifier.onNext(true)
    }

    private fun createFeedLoadRequest(
        subscriptionEntity: SubscriptionEntity,
        useFeedExtractor: Boolean
    ): FeedLoadRequest {
        if (!useFeedExtractor || fetchOptions.custom) {
            // RSS cannot certify selected-tab coverage, upcoming status, or a replacement window.
            return FeedLoadRequest(subscriptionEntity)
        }

        return try {
            val extractor = PodcastEpisodeStorage.withProfile(profileId) {
                NewPipe.getService(subscriptionEntity.serviceId)
                    .getFeedExtractor(subscriptionEntity.url)
            }
            val mode = feedScope?.takeUnless { it.serviceId == FeedScope.ALL_SERVICES }?.youtubeModeMask
                ?: subscriptionEntity.youtubeModeMask
            val showUpcoming = upcomingRequested ?: PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(context.getString(R.string.feed_show_future_items_key), true)
            FeedLoadRequest(
                subscriptionEntity,
                feedExtractor = extractor,
                upcomingTabs = if (extractor == null) {
                    emptySet()
                } else {
                    ScheduledLiveFeedSupplement.requestedTabs(
                        subscriptionEntity.serviceId,
                        mode,
                        showUpcoming,
                        fetchOptions.tabs,
                        fromFeedScreen = upcomingRequested != null
                    ) {
                        feedDatabaseManager.database().feedDAO().hasLiveMembership(profileId, subscriptionEntity.uid, mode)
                    }
                }
            )
        } catch (error: Throwable) {
            FeedLoadRequest(subscriptionEntity, feedExtractorError = error)
        }
    }

    private fun loadFullExtractionRequests(
        requests: List<FeedLoadRequest>,
        defaultSharedPreferences: SharedPreferences
    ): Flowable<Notification<FeedUpdateInfo>> {
        val batches = FeedExtractionPlanner.batchFullExtractions(requests) { request ->
            request.isFullYouTubeExtraction
        }

        return Flowable.fromIterable(batches.withIndex())
            .takeWhile { !cancelSignal.get() }
            .concatMap { (index, batch) ->
                val loadedBatch = loadRequests(
                    batch,
                    FeedExtractionPlanner.FULL_CHANNEL_PARALLELISM,
                    defaultSharedPreferences
                ) { it }

                if (index < batches.lastIndex) {
                    loadedBatch.concatWith(cancellableBatchDelay().toFlowable())
                } else {
                    loadedBatch
                }
            }
    }

    private fun <T : Any> loadRequests(
        requests: List<T>,
        parallelism: Int,
        defaultSharedPreferences: SharedPreferences,
        prepare: (T) -> FeedLoadRequest
    ): Flowable<Notification<FeedUpdateInfo>> = Flowable.fromIterable(requests)
        .takeWhile { !cancelSignal.get() }
        .flatMapSingle(
            { request ->
                Single.fromCallable { loadStreams(prepare(request), defaultSharedPreferences) }
                    .subscribeOn(Schedulers.io())
            },
            false,
            parallelism
        )

    private fun cancellableBatchDelay(): Completable = FeedExtractionPlanner.cancellableDelay(
        DELAY_BETWEEN_BATCHES_MILLIS.random(),
        cancelNotifier,
        Schedulers.computation(),
        cancelSignal::get
    )

    private fun broadcastProgress() {
        postEvent(
            FeedEventManager.Event.ProgressEvent(
                currentProgress.get(),
                maxProgress.get(),
                updateDescription = currentUpdateDescription
            )
        )
    }

    private fun loadStreams(
        request: FeedLoadRequest,
        defaultSharedPreferences: SharedPreferences,
        manualRequest: ChannelFeedRefreshRequest? = null
    ): Notification<FeedUpdateInfo> = PodcastEpisodeStorage.withProfile(profileId) {
        loadStreamsForProfile(request, defaultSharedPreferences, manualRequest)
    }

    private fun loadStreamsForProfile(
        request: FeedLoadRequest,
        defaultSharedPreferences: SharedPreferences,
        manualRequest: ChannelFeedRefreshRequest?
    ): Notification<FeedUpdateInfo> {
        val subscriptionEntity = request.subscriptionEntity
        var error: Throwable? = null
        val storeOriginalErrorAndRethrow = { e: Throwable ->
            // keep original to prevent blockingGet() from wrapping it into RuntimeException
            error = e
            throw e
        }

        try {
            // Requests may wait in a batch after candidate selection. Do not start fetching a
            // channel muted in the meantime unless this exact subscription was explicitly
            // selected. Completion still advances this batch's progress when it is skipped.
            val current = subscriptionManager.getSubscriptionById(subscriptionEntity.uid)
            if (current == null || !canRefreshSubscription(current, manualRequest)) return Notification.createOnComplete()
            val ticket = FeedRefreshTicket.begin(profileId, subscriptionEntity.uid)
            val updateMode = manualRequest?.updateMode
                ?: feedScope?.takeUnless { it.serviceId == FeedScope.ALL_SERVICES }?.youtubeModeMask
                ?: subscriptionEntity.youtubeModeMask
            val before = if (fetchOptions.custom) FeedCacheSnapshot.capture(feedDatabaseManager.database(), profileId, subscriptionEntity.uid, updateMode) else null
            val policy = fetchOptions.policy()
            var complete = false
            var fetchedTabs = emptySet<String>()
            // check for and load new streams
            // either by using the dedicated feed method or by getting the channel info
            var originalInfo: Info? = null
            var streams: List<StreamInfoItem>? = null
            val errors = ArrayList<Throwable>()

            request.feedExtractorError?.let { throw it }
            request.feedExtractor?.also { feedExtractor ->
                // the user wants to use a feed extractor and there is one, use it
                val feedInfo = FeedInfo.getInfo(feedExtractor)
                errors.addAll(feedInfo.errors)
                originalInfo = feedInfo
                streams = feedInfo.relatedItems
                if (request.supplementUpcoming) {
                    val stillEligible = {
                        val latest = subscriptionManager.getSubscriptionById(subscriptionEntity.uid)
                        latest != null && latest.url == subscriptionEntity.url &&
                            latest.serviceId == subscriptionEntity.serviceId &&
                            latest.youtubeModeMask == subscriptionEntity.youtubeModeMask &&
                            canRefreshSubscription(latest, manualRequest)
                    }
                    streams = ScheduledLiveFeedSupplement.load(
                        rss = feedInfo.relatedItems,
                        channelUrl = ScheduledLiveFeedSupplement.channelUrl(feedInfo.url, subscriptionEntity.url.orEmpty()),
                        stillEligible = stillEligible,
                        tabs = request.upcomingTabs,
                        errors = errors,
                        fetch = { tab -> getChannelTab(subscriptionEntity.serviceId, tab, true).blockingGet() }
                    )
                }
            }

            if (originalInfo == null) {
                // use the normal channel tabs extractor if either the user wants it, or
                // the current service does not have a dedicated feed extractor

                val channelInfo = getChannelInfo(
                    subscriptionEntity.serviceId,
                    subscriptionEntity.url,
                    true
                )
                    .onErrorReturn(storeOriginalErrorAndRethrow)
                    .blockingGet()
                errors.addAll(channelInfo.errors)
                originalInfo = channelInfo

                val loaded = FeedChannelTabLoader.loadResult(
                    tabs = channelInfo.tabs.filter { tab ->
                        if (fetchOptions.custom) ChannelTabHelper.getTabName(tab) in fetchOptions.tabs else ChannelTabHelper.fetchFeedChannelTab(context, defaultSharedPreferences, tab)
                    },
                    fetchFirst = { getChannelTab(subscriptionEntity.serviceId, it, true).blockingGet() },
                    fetchMore = { tab, page -> getMoreChannelTabItems(subscriptionEntity.serviceId, tab, page).blockingGet() },
                    isCancelled = cancelSignal::get,
                    oldestAllowedDate = policy.retentionCutoff ?: FeedDatabaseManager.oldestAllowedDate(context),
                    errors = errors,
                    maximumContinuationPages = FeedExtractionPlanner.continuationLimit(fetchOptions.extendedHistory),
                    policy = policy
                )
                streams = FeedFetchPolicy.preferSchedules(loaded.items.filterIsInstance<StreamInfoItem>())
                complete = loaded.complete
                fetchedTabs = loaded.tabs
            }

            val feedStreams = FeedItemDateResolver.forFeed(
                streams!!,
                OffsetDateTime.now(ZoneOffset.UTC)
            )

            return Notification.createOnNext(
                FeedUpdateInfo(
                    subscriptionEntity,
                    originalInfo!!,
                    feedStreams,
                    errors
                ).also { update ->
                    // A bounded RSS/Live-tab refresh never proves that all prior live memberships
                    // are obsolete. The full channel route must also have completed its fetch.
                    if (subscriptionEntity.serviceId == ServiceList.YouTube.serviceId) {
                        update.allowLiveMembershipReplacement = request.feedExtractor == null && complete &&
                            ChannelTabs.LIVESTREAMS in fetchedTabs
                    }
                    if (fetchOptions.custom) {
                        update.fetchContext = FeedRefreshContext(
                            options = fetchOptions,
                            policy = policy,
                            complete = complete && errors.isEmpty(),
                            tabs = fetchedTabs,
                            before = before,
                            ticket = ticket,
                            subscriptionService = subscriptionEntity.serviceId,
                            subscriptionUrl = subscriptionEntity.url,
                            modeMask = updateMode
                        )
                    }
                }
            )
        } catch (e: Throwable) {
            val description = "${subscriptionEntity.serviceId}:${subscriptionEntity.url}"
            val wrapper = FeedLoadService.RequestException(
                subscriptionEntity.uid,
                description,
                // do this to prevent blockingGet() from wrapping into RuntimeException
                error ?: e,
                fast = request.feedExtractor != null || request.feedExtractorError != null
            )
            return Notification.createOnError(wrapper)
        }
    }

    /**
     * Keep the feed and the stream tables small
     * to reduce loading times when trying to display the feed.
     * <br>
     * Remove streams from the feed which are older than [FeedDatabaseManager.oldestAllowedDate(context)].
     * Remove streams from the database which are not linked / used by any table.
     */
    private fun postProcessFeed(cleanUp: Boolean) = Completable.fromRunnable {
        postEvent(FeedEventManager.Event.ProgressEvent(R.string.feed_processing_message))
        // A one-channel refresh must not expire other channels' cached feed memberships.
        if (cleanUp) {
            if (fetchOptions.custom) {
                // Custom policies prune only a completed subscription/mode scope in its write
                // transaction. An incomplete refresh must not age unrelated cached memberships.
                feedDatabaseManager.database().streamDAO().deleteOrphans()
            } else {
                feedDatabaseManager.removeOrphansOrOlderStreams()
            }
        }

        postEvent(FeedEventManager.Event.SuccessResultEvent(feedResultsHolder.itemsErrors))
    }.doOnSubscribe {
        currentProgress.set(-1)
        maxProgress.set(-1)

        notificationUpdater.onNext(context.getString(R.string.feed_processing_message))
        postEvent(FeedEventManager.Event.ProgressEvent(R.string.feed_processing_message))
    }.subscribeOn(Schedulers.io())

    private fun canRefreshSubscription(
        subscription: SubscriptionEntity,
        manualRequest: ChannelFeedRefreshRequest?
    ): Boolean {
        if (manualRequest == null) return !cancelSignal.get() && !subscription.feedMuted
        return !cancelSignal.get() && manualRequest.profileId == profileId && manualRequest.matches(subscription) &&
            (manualRequest.retryMask == null || ProfileManager.getActiveProfileId(context) == profileId) &&
            SavedServicePolicy.canRefresh(
                subscription.serviceId,
                ServiceList.all().mapTo(mutableSetOf()) { it.serviceId },
                PluginManager.loadedProfileId,
                profileId
            )
    }

    private fun postEvent(event: FeedEventManager.Event) {
        synchronized(cancelSignal) {
            if (!cancelSignal.get()) {
                feedScope?.let { FeedEventManager.postEvent(it, event, profileId) }
            }
        }
    }

    private inner class NotificationConsumer : Consumer<Notification<FeedUpdateInfo>> {
        override fun accept(item: Notification<FeedUpdateInfo>) {
            if (cancelSignal.get()) return
            currentProgress.incrementAndGet()
            currentUpdateDescription = item.value?.name.orEmpty()
            notificationUpdater.onNext(currentUpdateDescription)

            broadcastProgress()
        }
    }

    private inner class DatabaseWriter(
        private val manualRequest: ChannelFeedRefreshRequest?
    ) : Function<Notification<FeedUpdateInfo>, Notification<FeedUpdateInfo>> {

        private val attention = FeedAttention(context, profileId)

        private fun recordAfterCommit(id: Long, mask: Int, reason: FeedFailureReason?): () -> Unit {
            val modes = mask.takeIf { it != 0 } ?: SubscriptionEntity.YOUTUBE_MODE_REGULAR
            val prior = if (reason == null) emptyList() else feedDatabaseManager.database().feedDAO().getRefreshUpdates(profileId, id, modes)
            return { attention.record(id, modes, reason, prior) }
        }

        override fun apply(notification: Notification<FeedUpdateInfo>): Notification<FeedUpdateInfo> {
            if (cancelSignal.get()) return Notification.createOnComplete()
            // Release bounded pre-fetch snapshots after this write, including retained worker results.
            val refresh = notification.value?.fetchContext
            notification.value?.fetchContext = null
            var archiveItems: List<StreamInfoItem>? = null
            var notificationCommitted: (() -> Unit)? = null
            var recordAttention: (() -> Unit)? = null
            var discarded = false
            try {
                feedDatabaseManager.database().runInTransaction {
                    when {
                        notification.isOnNext -> {
                            val info = notification.value!!
                            // A user can unsubscribe or mute while this channel is still fetching.
                            // Reread under the write transaction so its result cannot undo that choice.
                            val subscription = subscriptionManager.getSubscriptionById(info.uid)
                            if (subscription == null || !canRefreshSubscription(subscription, manualRequest)) {
                                info.newStreams = emptyList()
                                discarded = true
                                return@runInTransaction
                            }
                            val updateModeMask = manualRequest?.updateMode
                                ?: feedScope?.takeUnless { it.serviceId == FeedScope.ALL_SERVICES }?.youtubeModeMask
                                ?: info.youtubeModeMask

                            if (refresh != null && (
                                    subscription.serviceId != refresh.subscriptionService || subscription.url != refresh.subscriptionUrl ||
                                        subscription.serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID && subscription.youtubeModeMask and updateModeMask != updateModeMask
                                    )
                            ) {
                                discarded = true
                                return@runInTransaction
                            }
                            val replacement = if (refresh != null && info.errors.isEmpty() &&
                                !cancelSignal.get() && ProfileManager.getActiveProfileId(context) == profileId &&
                                ProfileManager.getProfile(context, profileId) != null && refresh.options == FeedFetchOptions.read(context)
                            ) {
                                FeedCacheReplacement.plan(
                                    database = feedDatabaseManager.database(),
                                    profile = profileId,
                                    subscription = info.uid,
                                    mode = updateModeMask,
                                    refresh = refresh,
                                    selected = info.streams,
                                    retention = refresh.policy.retentionCutoff ?: FeedDatabaseManager.oldestAllowedDate(context)
                                )
                            } else {
                                emptyList()
                            }

                            notification.value!!.newStreams = filterNewStreams(info.streams, subscription)
                            if (manualRequest == null) {
                                notificationCommitted = notificationRecorder?.invoke(feedDatabaseManager.database(), info, subscription)
                            }

                            recordAttention = recordAfterCommit(
                                info.uid,
                                updateModeMask,
                                if (info.errors.isEmpty()) null else FeedFailureReason.PARTIAL
                            )
                            feedDatabaseManager.upsertAll(
                                info.uid,
                                info.streams,
                                updateModeMask,
                                oldestAllowedDate = refresh?.policy?.retentionCutoff ?: FeedDatabaseManager.oldestAllowedDate(context),
                                uploaderAvatarUrl = info.avatarUrl,
                                // Custom policy writes replace only the scoped plan below. Partial,
                                // capped or excluded tabs cannot remove old live memberships.
                                isComplete = !fetchOptions.custom && refresh == null && info.errors.isEmpty() &&
                                    info.allowLiveMembershipReplacement
                            )
                            if (replacement.isNotEmpty()) {
                                FeedCacheReplacement.apply(feedDatabaseManager.database(), profileId, info.uid, updateModeMask, replacement)
                            }
                            subscriptionManager.updateFromInfo(info)
                            if (refresh != null && (
                                    cancelSignal.get() || ProfileManager.getActiveProfileId(context) != profileId || ProfileManager.getProfile(context, profileId) == null ||
                                        replacement.isNotEmpty() && (refresh.options != FeedFetchOptions.read(context) || !refresh.ticket.isCurrent())
                                    )
                            ) {
                                throw FeedRefreshDiscarded()
                            }
                            archiveItems = info.streams

                            if (info.errors.isNotEmpty()) {
                                feedResultsHolder.addErrors(
                                    info.errors.map {
                                        FeedLoadService.RequestException(
                                            info.uid,
                                            "${info.serviceId}:${info.url}",
                                            it
                                        )
                                    }
                                )
                                feedDatabaseManager.markAsOutdated(info.uid, updateModeMask)
                            }
                        }

                        notification.isOnError -> {
                            val error = notification.error
                            if (error is FeedLoadService.RequestException) {
                                val subscription =
                                    subscriptionManager.getSubscriptionById(
                                        error.subscriptionId
                                    )
                                if (subscription == null || !canRefreshSubscription(subscription, manualRequest)) {
                                    discarded = true
                                    return@runInTransaction
                                }
                                val updateModeMask = manualRequest?.updateMode
                                    ?: feedScope?.takeUnless { it.serviceId == FeedScope.ALL_SERVICES }?.youtubeModeMask
                                    ?: subscription.youtubeModeMask
                                recordAttention = recordAfterCommit(
                                    error.subscriptionId,
                                    updateModeMask,
                                    FeedFailureReason.from(error.cause, error.fast)
                                )
                                feedDatabaseManager.markAsOutdated(
                                    error.subscriptionId,
                                    updateModeMask
                                )
                            }
                            feedResultsHolder.addError(error!!)
                        }
                    }
                }
            } catch (_: FeedRefreshDiscarded) {
                return Notification.createOnComplete()
            }
            recordAttention?.invoke()
            notificationCommitted?.invoke()
            // Archive only after the Room write succeeds, without retaining it in the feed UI.
            archiveItems?.let { streams ->
                runCatching {
                    withFeedArchive(context) { archive ->
                        archive.record(profileId, streams)
                    }
                }
            }
            // Keep progress moving, but do not make a worker retry an intentionally skipped
            // channel because its stale result contains a partial or complete fetch failure.
            return if (discarded) Notification.createOnComplete() else notification
        }

        private fun filterNewStreams(list: List<StreamInfoItem>, subscription: SubscriptionEntity): List<StreamInfoItem> {
            val cutoff = org.schabi.newpipe.local.feed.notifications.ImportedNotificationBaseline.cutoff(context, subscription)
            return list.filter {
                !feedDatabaseManager.doesStreamExist(it) &&
                    it.uploadDate != null &&
                    it.uploadDate!!.offsetDateTime().toInstant().toEpochMilli() > cutoff &&
                    !StreamUploadDate.isSynthetic(it.serviceId, it.uploadDate?.isApproximation, it.textualUploadDate) &&
                    // Streams older than this date are automatically removed from the feed.
                    // Therefore, streams which are not in the database,
                    // but older than this date, are considered old.
                    it.uploadDate!!.offsetDateTime().isAfter(
                        FeedDatabaseManager.oldestAllowedDate(context)
                    )
            }
        }
    }

    companion object {

        /**
         * Constant used to check subscriptions with any enabled notification mode.
         */
        const val GROUP_NOTIFICATION_ENABLED = -2L

        /**
         * Wait a short random delay between full YouTube channel batches to avoid being rate
         * limited. Dedicated RSS-only feeds are not delayed.
         */
        private val DELAY_BETWEEN_BATCHES_MILLIS = (500L..1500L)
    }
}

private class FeedRefreshDiscarded : RuntimeException()

private data class FeedLoadRequest(
    val subscriptionEntity: SubscriptionEntity,
    val feedExtractor: FeedExtractor? = null,
    val feedExtractorError: Throwable? = null,
    val upcomingTabs: Set<String> = emptySet()
) {
    val supplementUpcoming: Boolean get() = upcomingTabs.isNotEmpty()
    val isFullYouTubeExtraction: Boolean
        get() = supplementUpcoming || FeedExtractionPlanner.isFullYouTubeExtraction(
            isYouTube = subscriptionEntity.serviceId == ServiceList.YouTube.serviceId,
            hasDedicatedFeedExtractor = feedExtractor != null,
            feedExtractorLookupFailed = feedExtractorError != null
        )
}
