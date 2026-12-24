package org.schabi.newpipe.local.subscription

import android.app.Application
import android.content.Context
import androidx.annotation.MainThread
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.xwray.groupie.Group
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.processors.BehaviorProcessor
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.database.feed.model.FeedLastUpdatedEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.info_list.ItemViewMode
import org.schabi.newpipe.ktx.throttleLatestDropOverflow
import org.schabi.newpipe.local.LibraryServiceScope
import org.schabi.newpipe.local.feed.FeedDatabaseManager
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.local.search.ContextualSearchHelper
import org.schabi.newpipe.local.subscription.item.ChannelItem
import org.schabi.newpipe.local.subscription.item.FeedGroupCardGridItem
import org.schabi.newpipe.local.subscription.item.FeedGroupCardItem
import org.schabi.newpipe.local.subscription.item.SubscriptionSeparatorItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.DEFAULT_THROTTLE_TIMEOUT
import org.schabi.newpipe.util.ThemeHelper.getItemViewMode

class SubscriptionViewModel(application: Application) : AndroidViewModel(application) {
    private var activeProfileId: String? = null
    private var feedGroupItemsDisposable = Disposable.empty()
    private var stateItemsDisposable = Disposable.empty()

    private val groupViewMode = BehaviorProcessor.createDefault(
        GroupViewMode(
            SubscriptionGroupViewPreferences.getLayout(application),
            SubscriptionGroupViewPreferences.getListViewMode(application)
                ?: !shouldUseGridForSubscription(application)
        )
    )

    private val mutableStateLiveData = MutableLiveData<SubscriptionState>()
    private val mutableFeedGroupsLiveData = MutableLiveData<Pair<List<Group>, Boolean>>()
    private val mutableFeedGroupStateLiveData = MutableLiveData<FeedGroupState>()
    private val attentionOnly = BehaviorProcessor.createDefault(false)
    private val filterQuery = BehaviorProcessor.createDefault("")
    private val serviceFilter = BehaviorProcessor.createDefault(SubscriptionServiceFilter.FOLLOW_SELECTED)
    private val serviceScope = Flowable.combineLatest(serviceFilter, FeedScope.changes(application)) { selection, selected ->
        LibraryServiceScope.resolve(selection, selected)
    }.distinctUntilChanged()
    val stateLiveData: LiveData<SubscriptionState> = mutableStateLiveData
    val feedGroupsLiveData: LiveData<Pair<List<Group>, Boolean>> = mutableFeedGroupsLiveData
    val feedGroupStateLiveData: LiveData<FeedGroupState> = mutableFeedGroupStateLiveData

    init {
        setProfile(ProfileManager.getActiveProfileId(application))
    }

    @MainThread
    fun setProfile(profileId: String) {
        if (activeProfileId == profileId) return

        stateItemsDisposable.dispose()
        feedGroupItemsDisposable.dispose()
        activeProfileId = profileId
        attentionOnly.onNext(false)
        serviceFilter.onNext(SubscriptionServiceFilter.FOLLOW_SELECTED)

        // The ViewModel survives activity recreation when switching profiles. Drop its cached
        // rows before observing the new profile, including when that profile has no subscriptions.
        mutableStateLiveData.value = SubscriptionState.LoadedState(emptyList())
        publishFeedGroups(FeedGroupState(emptyList(), getListViewMode(), getGroupLayout()))
        feedGroupItemsDisposable = observeFeedGroups(profileId)
        stateItemsDisposable = observeSubscriptions(profileId)
    }

    private fun observeFeedGroups(profileId: String): Disposable = Flowable
        .combineLatest(
            FeedDatabaseManager(getApplication(), profileId).groups(),
            groupViewMode.distinctUntilChanged(),
            filterQuery.distinctUntilChanged(),
            GroupColorPreferences(getApplication(), profileId).observe()
        ) { groups, mode, query, colors ->
            Triple(groups, mode, query) to colors
        }
        .throttleLatestDropOverflow(DEFAULT_THROTTLE_TIMEOUT, TimeUnit.MILLISECONDS)
        .map { (state, colors) ->
            val (feedGroups, mode, query) = state
            val filteredGroups = if (ContextualSearchHelper.isActive(query)) {
                feedGroups.filter { group ->
                    ContextualSearchHelper.matches(query, group.name)
                }
            } else {
                feedGroups
            }
            FeedGroupState(
                filteredGroups.map { group ->
                    if (mode.listViewMode) {
                        FeedGroupCardItem(group, colors[group.uid])
                    } else {
                        FeedGroupCardGridItem(group, colors[group.uid])
                    }
                },
                mode.listViewMode,
                mode.layout
            )
        }
        .subscribeOn(Schedulers.io())
        .observeOn(AndroidSchedulers.mainThread())
        .subscribe(
            ::publishFeedGroups,
            { mutableStateLiveData.value = SubscriptionState.ErrorState(it) }
        )

    private fun publishFeedGroups(state: FeedGroupState) {
        // Keep the existing groups/list API while publishing layout and items atomically to the UI.
        mutableFeedGroupsLiveData.value = state.groups to state.listViewMode
        mutableFeedGroupStateLiveData.value = state
    }

    private fun observeSubscriptions(profileId: String): Disposable {
        val subscriptionManager = SubscriptionManager(getApplication(), profileId)
        // Observe the complete profile so choices and saved order survive filtering.
        // Resolve the view's scope separately; filtering must never overwrite hidden saved rows.
        val subscriptions = subscriptionManager.getSubscriptionsForScope(
            scope = FeedScope(FeedScope.ALL_SERVICES, 0)
        )
            .subscribeOn(Schedulers.io())
            // Snapshot mutable entities before comparison so a later mutation cannot hide it.
            .map { channels -> channels.map { it.copy() } }
            .distinctUntilChanged()
            .throttleLatestDropOverflow(DEFAULT_THROTTLE_TIMEOUT, TimeUnit.MILLISECONDS)
        val failures = attentionOnly.distinctUntilChanged().switchMap { enabled ->
            if (enabled) {
                FeedDatabaseManager(getApplication(), profileId).database().feedDAO().failedUpdates(profileId)
                    .map { AttentionFilter(true, it) }
            } else {
                Flowable.just(AttentionFilter(false, emptyList()))
            }
        }
        return Flowable.combineLatest(
            subscriptions,
            SubscriptionLayout(getApplication(), profileId).observe(),
            filterQuery.distinctUntilChanged(),
            serviceScope,
            SubscriptionOrderPreferences(getApplication(), profileId).observe(),
            failures
        ) { entities, saved, query, scope, order, attention ->
            val failed = attention.masks(scope)
            val visible = entities.filter {
                scope.includes(it) && SubscriptionSearch.matches(query, it) &&
                    (!attention.enabled || (!it.feedMuted && it.uid in failed))
            }
            val visibleKeys = visible.map(SubscriptionLayout::key).toSet()
            val manual = SubscriptionLayout.reconcile(saved, entities.map(SubscriptionLayout::key))
            val arranged = SubscriptionLayout.visibleEntries(
                SubscriptionOrderPreferences.arrange(manual, entities, order),
                visibleKeys,
                attention.enabled || ContextualSearchHelper.isActive(query),
                scope.serviceId != SubscriptionServiceFilter.ALL_SERVICES
            )
            val targets = if (attention.enabled) {
                visible.associate { it.uid to AttentionTarget(it, failed.getValue(it.uid)) }
            } else {
                null
            }
            SubscriptionRows(visible, arranged, entities.map { it.serviceId }.distinct().sorted(), targets)
        }
            // Changes to hidden rows must not rebuild an unchanged displayed channel list.
            .distinctUntilChanged()
            .map { rows ->
                val byKey = rows.channels.associateBy(SubscriptionLayout::key)
                val items = rows.entries.mapNotNull { entry ->
                    if (entry.separator != null) {
                        SubscriptionSeparatorItem(entry)
                    } else {
                        byKey[entry.key]?.let { entity ->
                            ChannelItem(
                                entity.toChannelInfoItem(),
                                entity.uid,
                                ChannelItem.ItemVersion.MINI,
                                feedMuted = entity.feedMuted,
                                needsAttention = rows.targets != null
                            )
                        }
                    }
                }
                SubscriptionState.LoadedState(items, rows.serviceIds, rows.targets)
            }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe(
                { mutableStateLiveData.value = it },
                { mutableStateLiveData.value = SubscriptionState.ErrorState(it) }
            )
    }

    override fun onCleared() {
        super.onCleared()
        stateItemsDisposable.dispose()
        feedGroupItemsDisposable.dispose()
    }

    fun setListViewMode(newListViewMode: Boolean) {
        SubscriptionGroupViewPreferences.setListViewMode(getApplication(), newListViewMode)
        groupViewMode.onNext(GroupViewMode(null, newListViewMode))
    }

    fun getListViewMode(): Boolean {
        return groupViewMode.value?.listViewMode ?: true
    }

    fun setGroupLayout(layout: SubscriptionGroupLayout) {
        SubscriptionGroupViewPreferences.setLayout(getApplication(), layout)
        groupViewMode.onNext(GroupViewMode(layout, layout == SubscriptionGroupLayout.LIST))
    }

    fun getGroupLayout(): SubscriptionGroupLayout? = groupViewMode.value?.layout

    fun setFilterQuery(query: String) {
        filterQuery.onNext(ContextualSearchHelper.normalizeQuery(query))
    }

    fun setServiceFilter(serviceId: Int) {
        serviceFilter.onNext(serviceId)
    }

    fun showAttention(enabled: Boolean) = attentionOnly.onNext(enabled)

    internal data class AttentionFilter(val enabled: Boolean, val rows: List<FeedLastUpdatedEntity>) {
        fun masks(scope: FeedScope): Map<Long, Int> = rows.asSequence()
            .filter { scope.serviceId != SubscriptionEntity.YOUTUBE_SERVICE_ID || it.youtubeModeMask and scope.youtubeModeMask != 0 }
            .groupingBy { it.subscriptionId }
            .fold(0) { mask, row -> mask or row.youtubeModeMask }
    }

    data class AttentionTarget(val channel: SubscriptionEntity, val modeMask: Int)

    private data class SubscriptionRows(
        val channels: List<SubscriptionEntity>,
        val entries: List<SubscriptionLayout.Entry>,
        val serviceIds: List<Int>,
        val targets: Map<Long, AttentionTarget>?
    )

    private data class GroupViewMode(val layout: SubscriptionGroupLayout?, val legacyListViewMode: Boolean) {
        val listViewMode: Boolean get() = layout?.let { it == SubscriptionGroupLayout.LIST } ?: legacyListViewMode
    }

    data class FeedGroupState(val groups: List<Group>, val listViewMode: Boolean, val layout: SubscriptionGroupLayout?)

    sealed class SubscriptionState {
        data class LoadedState @JvmOverloads constructor(
            val subscriptions: List<Group>,
            val serviceIds: List<Int>? = null,
            val targets: Map<Long, AttentionTarget>? = null
        ) : SubscriptionState()
        data class ErrorState(val error: Throwable? = null) : SubscriptionState()
    }

    companion object {

        /**
         * Returns whether to use GridLayout mode for Subscription Fragment.
         *
         * ### Current mapping:
         *
         *  | ItemViewMode | ItemVersion | Span count |
         *  |---|---|---|
         *  | AUTO | MINI | 1 |
         *  | LIST | MINI | 1 |
         *  | CARD | GRID | > 1 (ThemeHelper defined) |
         *  | GRID | GRID | > 1 (ThemeHelper defined) |
         *
         *  @see [SubscriptionViewModel.shouldUseGridForSubscription] to modify Layout Manager
         */
        fun shouldUseGridForSubscription(context: Context): Boolean {
            val itemViewMode = getItemViewMode(context)
            return itemViewMode == ItemViewMode.GRID || itemViewMode == ItemViewMode.CARD
        }
    }
}
