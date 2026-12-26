package org.schabi.newpipe.local.feed

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.functions.Function5
import io.reactivex.rxjava3.processors.BehaviorProcessor
import io.reactivex.rxjava3.schedulers.Schedulers
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.App
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.dao.GroupPlaylistStatus
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.ktx.throttleLatestDropOverflow
import org.schabi.newpipe.local.feed.item.StreamItem
import org.schabi.newpipe.local.feed.service.FeedEventManager
import org.schabi.newpipe.local.feed.service.FeedEventManager.Event.ErrorResultEvent
import org.schabi.newpipe.local.feed.service.FeedEventManager.Event.ProgressEvent
import org.schabi.newpipe.local.feed.service.FeedEventManager.Event.SuccessResultEvent
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.DEFAULT_THROTTLE_TIMEOUT
import org.schabi.newpipe.util.StreamFilterSelection

class FeedViewModel(
    private val application: Application,
    groupId: Long = FeedGroupEntity.GROUP_ALL_ID,
    initialShowPlayedItems: Boolean,
    initialShowPartiallyPlayedItems: Boolean,
    initialShowFutureItems: Boolean
) : ViewModel() {
    private val profileId = ProfileManager.getActiveProfileId(application)
    private val feedDatabaseManager = FeedDatabaseManager(application, profileId)
    private val selectedGroup = BehaviorProcessor.createDefault(groupId)
    private val cachedFeedWindow = BehaviorProcessor.createDefault(FeedPagination.Window())
    private var loadedFeedCount = 0
    private var loadedFeedQuery: FeedQuery? = null
    private var allowAutomaticOlderPage = true
    private var cachedFeedScope: FeedScope? = null

    @Volatile
    private var activeQuery: FeedQuery? = null

    fun hasOlderCachedPage(): Boolean = FeedPagination.older(
        cachedFeedWindow.value ?: FeedPagination.Window(),
        loadedFeedCount
    ) != null

    fun hasNewerCachedPage(): Boolean {
        return (cachedFeedWindow.value ?: FeedPagination.Window()).offset > 0
    }

    fun showOlderCachedPage(): Boolean {
        val current = cachedFeedWindow.value ?: FeedPagination.Window()
        val next = FeedPagination.older(current, loadedFeedCount) ?: return false
        allowAutomaticOlderPage = true
        selectCachedWindow(next)
        return true
    }

    fun showNewerCachedPage(): Boolean {
        val current = cachedFeedWindow.value ?: FeedPagination.Window()
        val next = FeedPagination.newer(current) ?: return false
        // An empty previous page must not immediately send the user back to the next page.
        allowAutomaticOlderPage = false
        selectCachedWindow(next)
        return true
    }

    private fun resetCachedFeedWindow() {
        allowAutomaticOlderPage = true
        selectCachedWindow(FeedPagination.Window())
    }

    private fun selectCachedWindow(window: FeedPagination.Window) {
        loadedFeedCount = 0
        loadedFeedQuery = null
        cachedFeedWindow.onNext(window)
    }

    /** Changed predicates must search from the beginning, including previously skipped windows. */
    fun restartCachedPagination(): Boolean {
        allowAutomaticOlderPage = true
        if (cachedFeedWindow.value == FeedPagination.Window()) return false
        resetCachedFeedWindow()
        return true
    }

    fun selectGroup(groupId: Long) {
        if (groupId != selectedGroup.value) {
            resetCachedFeedWindow()
        }
        selectedGroup.onNext(groupId)
    }

    fun loadMoreCachedItems() {
        val window = cachedFeedWindow.value ?: FeedPagination.Window()
        val next = FeedPagination.expanded(window, loadedFeedCount)
        if (next != window) selectCachedWindow(next)
    }

    fun continueSparseResults(rendered: FeedState.LoadedState, visibleCount: Int, canScroll: Boolean): Boolean {
        val query = loadedFeedQuery ?: return false
        val currentState = mutableStateLiveData.value as? FeedState.LoadedState ?: return false
        if (!mutableStateLiveData.hasActiveObservers() || query !== activeQuery ||
            rendered.items !== currentState.items || query.window != cachedFeedWindow.value ||
            query.groupId != selectedGroup.value || query.scope != FeedScope.forFeeds(application)
        ) {
            return false
        }
        val next = FeedPagination.afterFiltering(query.window, loadedFeedCount, visibleCount, canScroll, allowAutomaticOlderPage)
            ?: return false
        selectCachedWindow(next)
        return true
    }

    private var quickFilterSelection = StreamFilterSelection.parse("")
    private val visibility = BehaviorProcessor.createDefault(
        FeedVisibilityQuery(initialShowPlayedItems, initialShowPartiallyPlayedItems, initialShowFutureItems)
    )

    fun updateVisibility(selection: StreamFilterSelection = quickFilterSelection) {
        quickFilterSelection = selection
        val next = FeedVisibilityQuery.resolve(
            getShowPlayedItemsFromPreferences(),
            getShowPartiallyPlayedItemsFromPreferences(),
            getShowFutureItemsFromPreferences(),
            selection
        )
        if (visibility.value != next) {
            restartCachedPagination()
            visibility.onNext(next)
        }
    }

    private val highlightBaselines = mutableMapOf<Pair<FeedScope, Long>, FeedHighlightBaseline>()
    private val refreshCompletions = mutableMapOf<Pair<FeedScope, Long>, FeedRefreshCompletions>()
    private var combineDisposable: Disposable? = null
    private val mutableStateLiveData = object : MutableLiveData<FeedState>() {
        override fun onActive() {
            combineDisposable = observeFeed()
        }

        override fun onInactive() {
            combineDisposable?.dispose()
            combineDisposable = null
            activeQuery = null
            loadedFeedQuery = null
        }
    }
    val stateLiveData: LiveData<FeedState> = mutableStateLiveData

    private val sortMode = BehaviorProcessor.createDefault(getSortMode())

    private fun observeFeed(): Disposable = Flowable.combineLatest(
        FeedScope.feedChanges(application).doOnNext { scope ->
            if (cachedFeedScope != null && cachedFeedScope != scope) resetCachedFeedWindow()
            cachedFeedScope = scope
        },
        sortMode.distinctUntilChanged(),
        visibility.distinctUntilChanged(),
        selectedGroup.distinctUntilChanged(),
        cachedFeedWindow.distinctUntilChanged(),
        Function5 {
                scope: FeedScope,
                sort: FeedSortMode,
                visible: FeedVisibilityQuery,
                group: Long,
                window: FeedPagination.Window
            ->
            FeedQuery(scope, sort, visible.played, visible.partial, visible.upcoming, group, window)
        }
    )
        .switchMap { query ->
            activeQuery = query
            // Observe committed content independently of progress. A progress tick must
            // neither query the database nor reconstruct all the StreamItems.
            val items = feedDatabaseManager.observeStreams(
                query.groupId,
                query.played,
                query.partial,
                query.future,
                query.scope,
                // The enum keeps the two optional SQL orderings mutually exclusive.
                sortByDiscovery = query.sortMode == FeedSortMode.DISCOVERY,
                limit = query.window.limit,
                offset = query.window.offset,
                sortByViews = query.sortMode == FeedSortMode.VIEWS_DESC
            )
                .throttleLatestDropOverflow(FEED_SNAPSHOT_INTERVAL_MILLIS, TimeUnit.MILLISECONDS)
                .distinctUntilChanged()
                .observeOn(Schedulers.computation())
                .map { streams -> streams.map(::StreamItem) }

            val playlists = if (query.groupId > 0) {
                feedDatabaseManager.database().remotePlaylistFeedDAO()
                    .status(profileId, query.groupId, query.scope.serviceId)
                    .distinctUntilChanged()
            } else {
                Flowable.just(GroupPlaylistStatus())
            }
            Flowable.combineLatest(
                FeedEventManager.events(query.scope, profileId),
                items,
                feedDatabaseManager.notLoadedCount(query.groupId, query.scope),
                feedDatabaseManager.oldestSubscriptionUpdate(query.groupId, query.scope),
                playlists,
                Function5 {
                        event: FeedEventManager.Event,
                        streamItems: List<StreamItem>,
                        notLoadedCount: Long,
                        oldestUpdate: List<OffsetDateTime?>,
                        playlistStatus: GroupPlaylistStatus
                    ->
                    val highlightAfter = highlightBaselines.getOrPut(query.scope to query.groupId) { FeedHighlightBaseline() }
                        .update(oldestUpdate.firstOrNull(), event is ProgressEvent)
                    val state = when (event) {
                        is ErrorResultEvent -> FeedState.ErrorState(event.error)

                        else -> FeedState.LoadedState(
                            streamItems,
                            oldestUpdate.firstOrNull(),
                            notLoadedCount,
                            (event as? SuccessResultEvent)?.itemsErrors.orEmpty(),
                            (event as? ProgressEvent)?.let {
                                FeedState.ProgressState(
                                    it.currentProgress,
                                    it.maxProgress,
                                    it.progressMessage,
                                    it.updateDescription
                                )
                            },
                            highlightAfter,
                            playlistStatus = playlistStatus
                        )
                    }
                    FeedResult(query, event, state)
                }
            )
        }
        .throttleLatestDropOverflow(DEFAULT_THROTTLE_TIMEOUT, TimeUnit.MILLISECONDS)
        .subscribeOn(Schedulers.io())
        .observeOn(AndroidSchedulers.mainThread())
        .subscribe(
            { (query, event, state) ->
                if (query !== activeQuery || query.groupId != selectedGroup.value ||
                    query.window != cachedFeedWindow.value
                ) {
                    return@subscribe
                }
                val scope = query.scope
                val group = query.groupId
                if (state is FeedState.LoadedState) {
                    loadedFeedCount = state.items.size
                    loadedFeedQuery = query
                }
                val completion = refreshCompletions.getOrPut(scope to group, ::FeedRefreshCompletions)
                    .update(event, (state as? FeedState.LoadedState)?.items)
                mutableStateLiveData.value = if (state is FeedState.LoadedState) {
                    state.copy(refreshCompletion = completion)
                } else {
                    state
                }
                if (event is ErrorResultEvent || event is SuccessResultEvent) {
                    FeedEventManager.reset(scope, event, profileId)
                }
            },
            { error -> mutableStateLiveData.value = FeedState.ErrorState(error) }
        )

    override fun onCleared() {
        super.onCleared()
        combineDisposable?.dispose()
        combineDisposable = null
        activeQuery = null
        loadedFeedQuery = null
    }

    private data class FeedQuery(
        val scope: FeedScope,
        val sortMode: FeedSortMode,
        val played: Boolean,
        val partial: Boolean,
        val future: Boolean,
        val groupId: Long,
        val window: FeedPagination.Window
    )

    private data class FeedResult(
        val query: FeedQuery,
        val event: FeedEventManager.Event,
        val state: FeedState
    )

    fun getSortMode(): FeedSortMode {
        val preferences = PreferenceManager.getDefaultSharedPreferences(application)
        val stored = preferences.getString(application.getString(R.string.feed_sort_mode_key), null)
        val selected = stored?.let { runCatching { FeedSortMode.valueOf(it) }.getOrNull() }
            ?: if (
                preferences.getBoolean(
                    application.getString(R.string.feed_sort_by_discovery_key),
                    false
                )
            ) {
                FeedSortMode.DISCOVERY
            } else {
                FeedSortMode.PUBLICATION
            }
        return if (selected == FeedSortMode.RELEVANCE &&
            !org.schabi.newpipe.recommendations.LocalRecommendations.enabled(application)
        ) {
            FeedSortMode.PUBLICATION
        } else {
            selected
        }
    }

    fun setSortMode(mode: FeedSortMode) {
        PreferenceManager.getDefaultSharedPreferences(application).edit {
            putString(application.getString(R.string.feed_sort_mode_key), mode.name)
            putBoolean(
                application.getString(R.string.feed_sort_by_discovery_key),
                mode == FeedSortMode.DISCOVERY
            )
        }
        resetCachedFeedWindow()
        sortMode.onNext(mode)
    }

    fun getSortByDiscovery(): Boolean = getSortMode() == FeedSortMode.DISCOVERY

    fun setSortByDiscovery(enabled: Boolean) {
        setSortMode(if (enabled) FeedSortMode.DISCOVERY else FeedSortMode.PUBLICATION)
    }

    fun setSaveShowPlayedItems(showPlayedItems: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(application).edit {
            putBoolean(application.getString(R.string.feed_show_watched_items_key), showPlayedItems)
        }
        updateVisibility()
    }

    fun getShowPlayedItemsFromPreferences() = getShowPlayedItemsFromPreferences(application)

    fun setSaveShowPartiallyPlayedItems(showPartiallyPlayedItems: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(application).edit {
            putBoolean(application.getString(R.string.feed_show_partially_watched_items_key), showPartiallyPlayedItems)
        }
        updateVisibility()
    }

    fun getShowPartiallyPlayedItemsFromPreferences() = getShowPartiallyPlayedItemsFromPreferences(application)

    fun setSaveShowFutureItems(showFutureItems: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(application).edit {
            putBoolean(application.getString(R.string.feed_show_future_items_key), showFutureItems)
        }
        updateVisibility()
    }

    fun getShowFutureItemsFromPreferences() = getShowFutureItemsFromPreferences(application)

    companion object {
        private const val FEED_SNAPSHOT_INTERVAL_MILLIS = 500L

        private fun getShowPlayedItemsFromPreferences(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(context.getString(R.string.feed_show_watched_items_key), true)

        private fun getShowPartiallyPlayedItemsFromPreferences(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(context.getString(R.string.feed_show_partially_watched_items_key), true)

        private fun getShowFutureItemsFromPreferences(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(context.getString(R.string.feed_show_future_items_key), true)

        fun getFactory(context: Context, groupId: Long) = viewModelFactory {
            initializer {
                FeedViewModel(
                    App.instance,
                    groupId,
                    // The chips apply visibility defaults after loading. Explicit selections
                    // must be able to reveal items hidden by those defaults.
                    true,
                    true,
                    true
                )
            }
        }
    }
}
