/*
 * Copyright 2019 Mauricio Colli <mauriciocolli@outlook.com>
 * FeedFragment.kt is part of NewPipe
 *
 * License: GPL-3.0+
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

package org.schabi.newpipe.local.feed

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Parcelable
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.core.content.edit
import androidx.core.os.bundleOf
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.lifecycle.ViewModelProvider
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.evernote.android.state.State
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.xwray.groupie.GroupieAdapter
import com.xwray.groupie.Item
import com.xwray.groupie.OnAsyncUpdateListener
import com.xwray.groupie.OnItemClickListener
import com.xwray.groupie.OnItemLongClickListener
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.databinding.FragmentFeedBinding
import org.schabi.newpipe.download.DownloadedAvailabilityIndex
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.error.UserAction
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.fragments.BaseStateFragment
import org.schabi.newpipe.fragments.MainFragment
import org.schabi.newpipe.info_list.ItemViewMode
import org.schabi.newpipe.info_list.StreamSelectionController
import org.schabi.newpipe.info_list.dialog.InfoItemDialog
import org.schabi.newpipe.info_list.dialog.StreamDialogEntry
import org.schabi.newpipe.ktx.animate
import org.schabi.newpipe.ktx.animateHideRecyclerViewAllowingScrolling
import org.schabi.newpipe.ktx.slideUp
import org.schabi.newpipe.learning.VideoNoteBadges
import org.schabi.newpipe.local.actions.RecentActionsDialog
import org.schabi.newpipe.local.feed.archive.FeedArchiveDialog
import org.schabi.newpipe.local.feed.item.StreamItem
import org.schabi.newpipe.local.feed.service.FeedLoadService
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.local.search.ContextualSearchHelper
import org.schabi.newpipe.local.search.ContextualSearchable
import org.schabi.newpipe.player.playqueue.SinglePlayQueue
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.recommendations.LocalRecommendations
import org.schabi.newpipe.themes.GlassFeedLayout
import org.schabi.newpipe.util.ContentBlockingHelper
import org.schabi.newpipe.util.DeviceUtils
import org.schabi.newpipe.util.GridLayoutManagerHelper
import org.schabi.newpipe.util.ListControlsHeader
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.MembersOnlyContentHelper
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.StreamFilterControls
import org.schabi.newpipe.util.StreamFilterSelection
import org.schabi.newpipe.util.StreamListFilter
import org.schabi.newpipe.util.ThemeHelper.getItemViewMode
import org.schabi.newpipe.util.ThemeHelper.shouldUseGridLayout

class FeedFragment : BaseStateFragment<FeedState>(), ContextualSearchable {
    private var _feedBinding: FragmentFeedBinding? = null
    private val feedBinding get() = _feedBinding!!

    private val disposables = CompositeDisposable()

    private lateinit var viewModel: FeedViewModel

    @State
    @JvmField
    var listState: Parcelable? = null

    private var groupId = FeedGroupEntity.GROUP_ALL_ID
    private var groupName = ""
    private var groupSelector: FeedGroupSelector? = null
    private var groupWatchAction: GroupWatchAction? = null
    private var oldestSubscriptionUpdate: OffsetDateTime? = null
    private var latestLoadedState: FeedState.LoadedState? = null
    private var contextualSearchQuery = ""
    private var groupSearchExpanded = false
    private lateinit var quickFilters: FeedQuickFilterState

    @State
    @JvmField
    var selectedStreamFilters = ""

    @State
    @JvmField
    var feedHeaderExpanded = true

    private var noteBadges: VideoNoteBadges? = null
    private var feedQuickAdd: org.schabi.newpipe.local.feed.quickadd.FeedQuickAddController? = null
    private var feedPreview: org.schabi.newpipe.local.feed.preview.FeedPreviewController? = null
    private lateinit var groupAdapter: GroupieAdapter
    private var streamSelection: StreamSelectionController? = null

    private lateinit var onSettingsChangeListener: SharedPreferences.OnSharedPreferenceChangeListener
    private var updateListViewModeOnResume = false
    private var updateFeedItems = true

    private var feedHasContent: Boolean? = null
    private var idleAnimator: RecyclerView.ItemAnimator? = null
    private var fastScroller: org.schabi.newpipe.local.history.ListFastScroller? = null
    private var pendingListUpdate: OnAsyncUpdateListener? = null
    private var displayedFeedState: FeedState.LoadedState? = null
    private var displayedFilterRequest = 0L
    private var relevanceSortDisposable: Disposable? = null
    private var relevanceSortRequest = 0L
    private var cachedPageMenuState: Pair<Boolean, Boolean>? = null
    private var seenStore: FeedSeenStore? = null
    private var firstUnpassedItem = RecyclerView.NO_POSITION

    private var glassLayout: GlassFeedLayout? = null
    private var glassBottomInset = 0

    private val feedHeaderOffsetListener = AppBarLayout.OnOffsetChangedListener { _, verticalOffset ->
        feedHeaderExpanded = verticalOffset == 0
    }

    init {
        setHasOptionsMenu(true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        groupId = arguments?.getLong(KEY_GROUP_ID, FeedGroupEntity.GROUP_ALL_ID)
            ?: FeedGroupEntity.GROUP_ALL_ID
        groupName = arguments?.getString(KEY_GROUP_NAME) ?: ""
        val storedFilter = PreferenceManager.getDefaultSharedPreferences(requireContext())
            .getString(streamFilterPreferenceKey(groupId), StreamListFilter.NONE.name)
        selectedStreamFilters = StreamFilterSelection.parse(storedFilter).encode()
        quickFilters = FeedQuickFilterState(
            PreferenceManager.getDefaultSharedPreferences(requireContext()),
            ProfileManager.getActiveProfileId(requireContext()),
            groupId,
            savedInstanceState
        )

        onSettingsChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == getString(R.string.feed_floating_refresh_key) || key == getString(R.string.feed_pull_to_refresh_key)) {
                updateRefreshControls()
            } else if (org.schabi.newpipe.util.ThemeHelper.isListLayoutPreference(requireContext(), key)) {
                updateListViewModeOnResume = true
            } else if (key == getString(R.string.feed_mark_scrolled_seen_key)) {
                if (!autoMarkSeenEnabled()) stopTrackingSeenScroll()
            } else if (ContentBlockingHelper.isPreferenceKey(requireContext(), key)) {
                restartFilteredPagination()
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_feed, container, false)
    }

    override fun onViewCreated(rootView: View, savedInstanceState: Bundle?) {
        // super.onViewCreated() calls initListeners() which require the binding to be initialized
        _feedBinding = FragmentFeedBinding.bind(rootView)
        groupWatchAction = GroupWatchAction(this, { groupId }, { groupName })
        seenStore = FeedSeenStore(requireContext(), ProfileManager.getActiveProfileId(requireContext()))
        super.onViewCreated(rootView, savedInstanceState)
        PreferenceManager.getDefaultSharedPreferences(requireContext())
            .registerOnSharedPreferenceChangeListener(onSettingsChangeListener)

        val factory = FeedViewModel.getFactory(requireContext(), groupId)
        viewModel = ViewModelProvider(this, factory)[FeedViewModel::class.java]
        updateFeedSortHeader()
        viewModel.updateVisibility(quickFilters.selection(selectedStreamFilters))
        childFragmentManager.setFragmentResultListener(FeedVisibilityDialog.RESULT_KEY, viewLifecycleOwner) { _, _ ->
            restartFilteredPagination()
        }
        viewModel.stateLiveData.observe(viewLifecycleOwner) { it?.let(::handleResult) }

        groupAdapter = GroupieAdapter().apply {
            setOnItemClickListener(listenerStreamItem)
            setOnItemLongClickListener(listenerStreamItem)
        }
        DownloadedAvailabilityIndex.updates.observe(viewLifecycleOwner) {
            if (quickFilters.selection(selectedStreamFilters).downloadedOnly) {
                restartFilteredPagination()
            } else {
                groupAdapter.notifyDataSetChanged()
            }
        }
        DownloadedAvailabilityIndex.requestRefresh(requireContext())
        streamSelection = StreamSelectionController(
            this,
            feedBinding.itemsList,
            {
                (0 until groupAdapter.itemCount).mapNotNull { position ->
                    (groupAdapter.getItem(position) as? StreamItem)
                        ?.streamWithState?.stream?.toStreamInfoItem()
                }
            },
            { position ->
                if (position in 0 until groupAdapter.itemCount) {
                    (groupAdapter.getItem(position) as? StreamItem)
                        ?.streamWithState?.stream?.toStreamInfoItem()
                } else {
                    null
                }
            }
        )

        streamSelection?.setHideFromAll({ groupId == FeedGroupEntity.GROUP_ALL_ID }) { items ->
            val profile = ProfileManager.getActiveProfileId(requireContext())
            val keys = items.map { FeedSeenLedger.identity(it.serviceId, it.url) }.toSet()
            val added = HiddenFeedVideos.hide(requireContext(), profile, keys)
            refreshHiddenVideos()
            Snackbar.make(feedBinding.root, R.string.hidden_videos_all, Snackbar.LENGTH_LONG)
                .setAction(R.string.undo) {
                    if (isAdded && _feedBinding != null && ProfileManager.getActiveProfileId(requireContext()) == profile) {
                        HiddenFeedVideos.restore(requireContext(), profile, added)
                        refreshHiddenVideos()
                    }
                }.show()
        }

        val restoreFeedHeaderExpanded = feedHeaderExpanded
        feedBinding.feedHeader.addOnOffsetChangedListener(feedHeaderOffsetListener)
        feedBinding.feedHeader.post {
            _feedBinding?.feedHeader?.setExpanded(restoreFeedHeaderExpanded, false)
        }

        feedBinding.itemsList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                super.onScrolled(recyclerView, dx, dy)
                if (dy <= 0 || groupAdapter.itemCount == 0) return
                val layout = recyclerView.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
                    ?: return
                markItemsPassedByUser(layout.findFirstVisibleItemPosition())
                if (layout.findLastVisibleItemPosition() >= groupAdapter.itemCount - 12) {
                    viewModel.loadMoreCachedItems()
                }
            }

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                when (newState) {
                    RecyclerView.SCROLL_STATE_DRAGGING -> {
                        val layout = recyclerView.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
                        firstUnpassedItem = layout?.findFirstVisibleItemPosition()
                            ?: RecyclerView.NO_POSITION
                    }

                    RecyclerView.SCROLL_STATE_IDLE -> stopTrackingSeenScroll()
                }
                // Check if we scrolled to the top
                if (newState == RecyclerView.SCROLL_STATE_IDLE &&
                    !recyclerView.canScrollVertically(-1)
                ) {
                    if (tryGetNewItemsLoadedButton()?.isVisible == true) {
                        hideNewItemsLoaded(true)
                    }
                }
            }
        })

        feedBinding.itemsList.adapter = groupAdapter
        org.schabi.newpipe.views.JumpToTop.attach(feedBinding.itemsList)
        fastScroller = org.schabi.newpipe.local.history.ListFastScroller.attach(feedBinding.itemsList)
        idleAnimator = feedBinding.itemsList.itemAnimator
        feedQuickAdd = org.schabi.newpipe.local.feed.quickadd.FeedQuickAddController(feedBinding.itemsList)
        feedPreview = org.schabi.newpipe.local.feed.preview.FeedPreviewController(feedBinding.itemsList, { stream, queue ->
            NavigationHelper.openVideoDetailFragment(requireContext(), fm, stream.serviceId, stream.url, stream.title, queue, false)
        })
        noteBadges = VideoNoteBadges(requireContext(), Runnable { groupAdapter.notifyDataSetChanged() })
        noteBadges?.watch(feedBinding.itemsList)
        setupListViewMode()
        activity.supportActionBar?.let {
            groupSelector = FeedGroupSelector(requireContext(), it, { groupId }, ::selectFeedGroup)
        }
    }

    override fun onPause() {
        if (parentFragment is MainFragment) groupSelector?.detach()
        stopTrackingSeenScroll()
        glassLayout?.detach()
        glassLayout = null
        feedPreview?.stop()
        super.onPause()
        listState = feedBinding.itemsList.layoutManager?.onSaveInstanceState()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (view != null) {
            GridLayoutManagerHelper.preserveScrollPosition(feedBinding.itemsList) {
                GridLayoutManagerHelper.reinflateViewHolders(feedBinding.itemsList)
                setupListViewMode()
                viewModel.stateLiveData.value?.let { handleResult(it) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        feedBinding.listControls.streamFilterChips.watchFilterChipGroup.isVisible =
            PreferenceManager.getDefaultSharedPreferences(requireContext()).getBoolean(getString(R.string.enable_watch_history_key), true)
        val activeProfile = ProfileManager.getActiveProfileId(requireContext())
        if (quickFilters.profileId != activeProfile) {
            quickFilters = FeedQuickFilterState(PreferenceManager.getDefaultSharedPreferences(requireContext()), activeProfile, groupId)
            bindStreamFilters()
        }
        viewModel.updateVisibility(quickFilters.selection(selectedStreamFilters))
        if (seenStore?.profileId != activeProfile) {
            stopTrackingSeenScroll()
            seenStore = FeedSeenStore(requireContext(), activeProfile)
            latestLoadedState?.let { showFilteredFeedItems(it, false) }
        }
        val host = activity as? MainActivity
        if (parentFragment is MainFragment && host != null) {
            glassLayout = GlassFeedLayout.attach(feedBinding, host) { inset ->
                glassBottomInset = inset
                updateRefreshControls()
            }
        }
        updateRelativeTimeViews()

        if (updateListViewModeOnResume) {
            updateListViewModeOnResume = false

            setupListViewMode()
            if (viewModel.stateLiveData.value != null) {
                handleResult(viewModel.stateLiveData.value!!)
            }
        }
        displayedFeedState?.let { continueSparseResultsWhenReady(it, groupAdapter.itemCount, displayedFilterRequest) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::quickFilters.isInitialized) quickFilters.save(outState)
    }

    private fun autoMarkSeenEnabled(): Boolean {
        return PreferenceManager.getDefaultSharedPreferences(requireContext()).getBoolean(
            getString(R.string.feed_mark_scrolled_seen_key),
            false
        )
    }

    /**
     * Only forward user gestures can mark passed rows. Programmatic scroll restoration,
     * group changes, page jumps and initial layout never enter this tracking state.
     */
    private fun markItemsPassedByUser(firstVisible: Int) {
        val start = firstUnpassedItem
        if (start == RecyclerView.NO_POSITION || firstVisible <= start ||
            !autoMarkSeenEnabled()
        ) {
            return
        }
        val store = seenStore ?: return
        val end = firstVisible.coerceAtMost(groupAdapter.itemCount)
        for (index in start until end) {
            val item = groupAdapter.getItem(index) as? StreamItem ?: continue
            if (!item.isWatched && !item.isSeen && store.update(item.seenIdentity, true)) {
                // The item is already above the viewport; its next bind displays the marker.
                item.isSeen = true
            }
        }
        firstUnpassedItem = firstVisible
    }

    private fun stopTrackingSeenScroll() {
        firstUnpassedItem = RecyclerView.NO_POSITION
        seenStore?.flush()
    }

    private fun selectFeedGroup(id: Long, name: String) {
        stopTrackingSeenScroll()
        val changed = groupId != id
        groupId = id
        groupName = name
        // Preserve the selection across view and process recreation without adding screens.
        if (arguments == null) arguments = Bundle()
        requireArguments().putLong(KEY_GROUP_ID, id)
        requireArguments().putString(KEY_GROUP_NAME, name)
        activity.invalidateOptionsMenu()
        if (!changed) return
        invalidateFilteredSnapshot()
        feedPreview?.stop()
        listState = null
        latestLoadedState = null
        feedBinding.loadGroupPlaylists.isVisible = false
        feedBinding.hiddenGroupPlaylists.isVisible = false
        oldestSubscriptionUpdate = null
        feedHasContent = null
        hideNewItemsLoaded(false)
        groupAdapter.clear()
        feedBinding.itemsList.scrollToPosition(0)
        selectedStreamFilters = StreamFilterSelection.parse(
            PreferenceManager.getDefaultSharedPreferences(requireContext())
                .getString(streamFilterPreferenceKey(id), "")
        ).encode()
        quickFilters = FeedQuickFilterState(
            PreferenceManager.getDefaultSharedPreferences(requireContext()),
            ProfileManager.getActiveProfileId(requireContext()),
            id
        )
        bindStreamFilters()
        viewModel.updateVisibility(quickFilters.selection(selectedStreamFilters))
        viewModel.selectGroup(id)
        updateFeedSortHeader()
    }

    private fun setupListViewMode() {
        updateFeedItems = true
        // does everything needed to setup the layouts for grid or list modes
        val gridMode = shouldUseGridLayout(context)
        val minimumItemWidth = resources.getDimensionPixelSize(
            R.dimen.video_item_grid_thumbnail_image_width
        ) + resources.getDimensionPixelSize(R.dimen.video_item_search_padding) * 2
        feedBinding.itemsList.layoutManager = if (gridMode) {
            GridLayoutManagerHelper.create(
                feedBinding.itemsList,
                minimumItemWidth,
                GridLayoutManagerHelper.getPreferredSpanCount(requireContext())
            ) { spanCount ->
                groupAdapter.spanCount = spanCount
                groupAdapter.spanSizeLookup
            }
        } else {
            groupAdapter.spanCount = 1
            GridLayoutManager(requireContext(), 1).apply {
                spanSizeLookup = groupAdapter.spanSizeLookup
            }
        }
    }

    override fun initListeners() {
        super.initListeners()
        feedBinding.refreshRootView.setOnClickListener { reloadContent() }
        updateRefreshControls()
        feedBinding.refreshIcon.setOnClickListener { reloadContent() }
        feedBinding.loadGroupPlaylists.setOnClickListener { reloadContent() }
        feedBinding.hiddenGroupPlaylists.text = getString(R.string.feed_group_playlist_scope, getString(R.string.feed_all_platforms_title))
        feedBinding.feedFloatingRefresh.setOnClickListener {
            if (feedBinding.refreshProgressContainer.isVisible) {
                feedBinding.cancelRefreshButton.performClick()
            } else {
                reloadContent()
            }
        }
        feedBinding.refreshSubtitleText.setOnClickListener { showNotLoadedSubscriptions() }
        feedBinding.swipeRefreshLayout.setOnRefreshListener {
            refreshFeed(ignoreOutdatedThreshold = FeedRefreshControls.forceGroupSwipe(groupId))
        }
        // Match the native pull gesture indicator to the active Material theme.
        feedBinding.swipeRefreshLayout.setColorSchemeColors(
            com.google.android.material.color.MaterialColors.getColor(
                feedBinding.swipeRefreshLayout,
                com.google.android.material.R.attr.colorPrimary
            )
        )
        feedBinding.cancelRefreshButton.setOnClickListener {
            it.isEnabled = false
            feedBinding.feedFloatingRefresh.isEnabled = false
            FeedLoadService.cancel(requireContext())
        }
        feedBinding.swipeRefreshLayout.setOnChildScrollUpCallback { _, _ ->
            // Restored app-bar position must not change the gesture between Home and
            // feeds opened from Subscriptions. Only content above the viewport blocks it.
            feedBinding.itemsList.canScrollVertically(-1)
        }
        feedBinding.newItemsLoadedButton.setOnClickListener {
            scrollToTop()
        }
        bindStreamFilters()
    }

    private fun showFeedSortDialog() {
        val modes = buildList {
            add(FeedSortMode.PUBLICATION)
            add(FeedSortMode.DISCOVERY)
            add(FeedSortMode.VIEWS_DESC)
            if (LocalRecommendations.enabled(requireContext())) {
                add(FeedSortMode.RELEVANCE)
            }
        }
        val labels = modes.map { mode ->
            getString(
                when (mode) {
                    FeedSortMode.PUBLICATION -> R.string.feed_sort_publication
                    FeedSortMode.DISCOVERY -> R.string.feed_sort_discovery
                    FeedSortMode.RELEVANCE -> R.string.feed_sort_relevance
                    FeedSortMode.VIEWS_DESC -> R.string.feed_sort_views
                }
            )
        }.toTypedArray()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.feed_sort_title)
            .setSingleChoiceItems(
                labels,
                modes.indexOf(viewModel.getSortMode()).coerceAtLeast(0)
            ) { dialog, which ->
                viewModel.setSortMode(modes[which])
                updateFeedSortHeader()
                activity.invalidateOptionsMenu()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun updateFeedSortHeader() {
        val controls = _feedBinding?.listControls ?: return
        if (!::viewModel.isInitialized) return
        val label = getString(
            when (viewModel.getSortMode()) {
                FeedSortMode.PUBLICATION -> R.string.feed_sort_publication
                FeedSortMode.DISCOVERY -> R.string.feed_sort_discovery
                FeedSortMode.RELEVANCE -> R.string.feed_sort_relevance
                FeedSortMode.VIEWS_DESC -> R.string.feed_sort_views
            }
        )
        val compact = when (viewModel.getSortMode()) {
            FeedSortMode.PUBLICATION -> R.string.feed_sort_short_publication
            FeedSortMode.DISCOVERY -> R.string.feed_sort_short_discovery
            FeedSortMode.RELEVANCE -> R.string.feed_sort_short_relevance
            FeedSortMode.VIEWS_DESC -> R.string.feed_sort_short_popularity
        }
        ListControlsHeader.setSortLabel(controls, getString(compact), getString(R.string.playlist_sort_content_description, label))
    }

    private fun bindStreamFilters() {
        ListControlsHeader.setSortVisible(feedBinding.listControls, true)
        feedBinding.listControls.sortButton.setOnClickListener { showFeedSortDialog() }
        updateFeedSortHeader()
        StreamFilterControls.bind(
            feedBinding.listControls.streamFilterChips,
            selectedStreamFilters,
            showContentTypes = true,
            showAudio = true,
            showHistoryDetails = true,
            showHistoryCategories = true
        ) { selection ->
            selectedStreamFilters = selection
            PreferenceManager.getDefaultSharedPreferences(requireContext()).edit {
                putString(streamFilterPreferenceKey(groupId), selectedStreamFilters)
            }
            restartFilteredPagination()
        }
        feedBinding.listControls.streamFilterChips.filterAll.setText(R.string.filter_all_visible)
        feedBinding.listControls.streamFilterChips.filterWatchAll.setText(R.string.filter_all_visible)
        FeedQuickFilterControls.bind(feedBinding, quickFilters) {
            restartFilteredPagination()
        }
    }

    private fun invalidateFilteredSnapshot() {
        relevanceSortRequest++
        relevanceSortDisposable?.dispose()
        relevanceSortDisposable = null
        pendingListUpdate = null
        displayedFeedState = null
    }

    private fun restartFilteredPagination() {
        if (!::viewModel.isInitialized) return
        viewModel.updateVisibility(quickFilters.selection(selectedStreamFilters))
        stopTrackingSeenScroll()
        listState = null
        invalidateFilteredSnapshot()
        if (viewModel.restartCachedPagination()) {
            updateFeedItems = true
        } else {
            latestLoadedState?.let { showFilteredFeedItems(it, false) }
        }
    }

    fun scrollToTop() {
        val binding = _feedBinding ?: return
        if (tryGetNewItemsLoadedButton()?.isVisible == true) {
            hideNewItemsLoaded(true)
        }
        binding.itemsList.stopScroll()
        binding.itemsList.scrollToPosition(0)
        binding.feedHeader.setExpanded(true, true)
    }

    // /////////////////////////////////////////////////////////////////////////
    // Menu
    // /////////////////////////////////////////////////////////////////////////

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        menu.add(Menu.NONE, R.id.restore_all_videos, Menu.NONE, R.string.restore_hidden_videos)

        // Home owns its selected tab title; a retained Feed page must not overwrite it.
        if (parentFragment !is MainFragment) {
            activity.supportActionBar?.setDisplayShowTitleEnabled(true)
            activity.supportActionBar?.setTitle(R.string.fragment_feed_title)
            activity.supportActionBar?.subtitle = null
        }
        if (parentFragment !is MainFragment || isResumed) {
            groupSelector?.attach(activity.findViewById<View>(R.id.toolbar_contextual_search_container)?.isVisible == true)
        }

        inflater.inflate(R.menu.menu_feed_fragment, menu)
        val localSearch = menu.findItem(R.id.menu_item_search_content)
        localSearch.isVisible = GroupFeedSearchPolicy.showLocalSearch(parentFragment)
        if (localSearch.isVisible) {
            org.schabi.newpipe.util.ExpandableSearchViewHelper.configure(
                localSearch,
                getString(
                    R.string.contextual_search_hint,
                    groupName.ifBlank { getString(R.string.fragment_feed_title) }
                ),
                contextualSearchQuery,
                groupSearchExpanded,
                { query -> setContextualSearchQuery(query) },
                { expanded -> groupSearchExpanded = expanded }
            )
        }
        menu.findItem(R.id.menu_item_feed_channels)?.isVisible =
            groupId != FeedGroupEntity.GROUP_ALL_ID
        menu.findItem(R.id.menu_item_feed_mark_group_watched)?.isVisible = groupWatchAction?.available() == true
    }

    override fun onPrepareOptionsMenu(menu: Menu) {
        super.onPrepareOptionsMenu(menu)
        menu.findItem(R.id.restore_all_videos)?.isVisible = groupId == FeedGroupEntity.GROUP_ALL_ID &&
            HiddenFeedVideos.read(requireContext(), ProfileManager.getActiveProfileId(requireContext())).isNotEmpty()
        menu.findItem(R.id.menu_item_feed_mark_group_watched)?.isVisible = groupWatchAction?.available() == true
        val chronological = viewModel.getSortMode() in listOf(FeedSortMode.PUBLICATION, FeedSortMode.DISCOVERY)
        menu.findItem(R.id.menu_item_feed_older_cached)?.setTitle(
            if (chronological) R.string.feed_older_cached_page else R.string.feed_next_cached_page
        )
        menu.findItem(R.id.menu_item_feed_newer_cached)?.setTitle(
            if (chronological) R.string.feed_newer_cached_page else R.string.feed_previous_cached_page
        )
        menu.findItem(R.id.menu_item_feed_older_cached)?.isVisible =
            viewModel.hasOlderCachedPage()
        menu.findItem(R.id.menu_item_feed_newer_cached)?.isVisible =
            viewModel.hasNewerCachedPage()
    }

    private fun refreshHiddenVideos() {
        restartFilteredPagination()
        activity.invalidateOptionsMenu()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.restore_all_videos && groupId == FeedGroupEntity.GROUP_ALL_ID) {
            val profile = ProfileManager.getActiveProfileId(requireContext())
            val hidden = HiddenFeedVideos.read(requireContext(), profile)
            MaterialAlertDialogBuilder(requireContext())
                .setMessage(getString(R.string.restore_hidden_video_count, hidden.size))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok) { _, _ ->
                    if (isAdded && _feedBinding != null && ProfileManager.getActiveProfileId(requireContext()) == profile) {
                        HiddenFeedVideos.restore(requireContext(), profile, hidden)
                        refreshHiddenVideos()
                    }
                }.show()
            return true
        }
        if (item.itemId == R.id.menu_item_feed_mark_group_watched) {
            groupWatchAction?.show()
            return true
        }
        if (item.itemId == R.id.menu_item_feed_older_cached) {
            stopTrackingSeenScroll()
            if (viewModel.showOlderCachedPage()) {
                listState = null
                feedBinding.itemsList.scrollToPosition(0)
                activity.invalidateOptionsMenu()
            }
            return true
        } else if (item.itemId == R.id.menu_item_feed_newer_cached) {
            stopTrackingSeenScroll()
            if (viewModel.showNewerCachedPage()) {
                listState = null
                feedBinding.itemsList.scrollToPosition(0)
                activity.invalidateOptionsMenu()
            }
            return true
        }
        if (item.itemId == R.id.menu_item_feed_archive) {
            FeedArchiveDialog.show(this)
            return true
        } else if (item.itemId == R.id.menu_item_recent_actions) {
            RecentActionsDialog.show(this)
            return true
        } else if (item.itemId == R.id.menu_item_feed_refresh_all) {
            refreshFeed(ignoreOutdatedThreshold = true)
            return true
        } else if (item.itemId == R.id.menu_item_feed_channels) {
            when (GroupChannelsNavigationHost.forOpenedFeedGroup()) {
                GroupChannelsNavigationHost.ACTIVITY -> {
                    NavigationHelper.openGroupChannelsFragment(
                        requireActivity().supportFragmentManager,
                        groupId,
                        groupName
                    )
                }
            }
            return true
        } else if (item.itemId == R.id.menu_item_feed_sort) {
            showFeedSortDialog()
            return true
        } else if (item.itemId == R.id.menu_item_feed_help) {
            val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())

            val usingDedicatedMethod = sharedPreferences
                .getBoolean(getString(R.string.feed_use_dedicated_fetch_method_key), false)
            val enableDisableButtonText = when {
                usingDedicatedMethod -> R.string.feed_use_dedicated_fetch_method_disable_button
                else -> R.string.feed_use_dedicated_fetch_method_enable_button
            }

            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.feed_use_dedicated_fetch_method_title)
                .setMessage(R.string.feed_use_dedicated_fetch_method_help_text)
                .setNeutralButton(enableDisableButtonText) { _, _ ->
                    sharedPreferences.edit {
                        putBoolean(getString(R.string.feed_use_dedicated_fetch_method_key), !usingDedicatedMethod)
                    }
                }
                .setPositiveButton(resources.getString(R.string.ok), null)
                .show()
            return true
        } else if (item.itemId == R.id.menu_item_feed_toggle_played_items) {
            showStreamVisibilityDialog()
        }

        return super.onOptionsItemSelected(item)
    }

    private data class VisibilityDialogItem(val title: Int, val key: Int, val checked: Boolean)

    private fun showStreamVisibilityDialog() {
        val context = requireContext()
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        fun preferenceItem(title: Int, key: Int, default: Boolean = true) = VisibilityDialogItem(title, key, preferences.getBoolean(getString(key), default))

        val dialogItems = buildList {
            add(
                VisibilityDialogItem(
                    R.string.feed_show_watched,
                    R.string.feed_show_watched_items_key,
                    viewModel.getShowPlayedItemsFromPreferences()
                )
            )
            add(
                VisibilityDialogItem(
                    R.string.feed_show_partially_watched,
                    R.string.feed_show_partially_watched_items_key,
                    viewModel.getShowPartiallyPlayedItemsFromPreferences()
                )
            )
            add(
                VisibilityDialogItem(
                    R.string.feed_show_upcoming,
                    R.string.feed_show_future_items_key,
                    viewModel.getShowFutureItemsFromPreferences()
                )
            )
            add(preferenceItem(R.string.channel_tab_livestreams, R.string.feed_show_live_items_key))
            add(preferenceItem(R.string.videos_string, R.string.feed_show_video_items_key))
            add(preferenceItem(R.string.channel_tab_shorts, R.string.feed_show_shorts_items_key))
            if (MembersOnlyContentHelper.shouldHide(context)) {
                add(preferenceItem(R.string.members_only, R.string.feed_show_members_only_items_key, DEFAULT_SHOW_MEMBERS_ONLY_IN_FEED))
            }
        }
        FeedVisibilityDialog.show(
            this,
            dialogItems.map { it.title }.toIntArray(),
            dialogItems.map { it.key }.toIntArray(),
            dialogItems.map { it.checked }.toBooleanArray(),
            readFeedCutoffDate(preferences)
        )
    }

    private fun readFeedCutoffDate(preferences: SharedPreferences): LocalDate? {
        val key = getString(R.string.feed_date_filter_epoch_day_key)
        return if (preferences.contains(key)) LocalDate.ofEpochDay(preferences.getLong(key, 0L)) else null
    }

    override fun onDestroyOptionsMenu() {
        groupSelector?.detach()
        super.onDestroyOptionsMenu()
        if (
            (groupName != "") &&
            (activity?.supportActionBar?.subtitle == groupName)
        ) {
            activity?.supportActionBar?.subtitle = null
        }
    }

    override fun onDestroy() {
        disposables.dispose()
        super.onDestroy()

        if (
            (groupName != "") &&
            (activity?.supportActionBar?.subtitle == groupName)
        ) {
            activity?.supportActionBar?.subtitle = null
        }
    }

    override fun onDestroyView() {
        groupWatchAction?.close()
        groupWatchAction = null
        stopTrackingSeenScroll()
        seenStore = null
        fastScroller?.close()
        fastScroller = null
        feedQuickAdd?.dispose()
        feedQuickAdd = null
        feedPreview?.dispose()
        feedPreview = null
        groupSelector?.dispose()
        groupSelector = null
        streamSelection?.destroy()
        streamSelection = null
        PreferenceManager.getDefaultSharedPreferences(requireContext())
            .unregisterOnSharedPreferenceChangeListener(onSettingsChangeListener)

        // Ensure that all animations are canceled
        tryGetNewItemsLoadedButton()?.clearAnimation()

        feedBinding.feedHeader.removeOnOffsetChangedListener(feedHeaderOffsetListener)
        noteBadges?.unwatch(feedBinding.itemsList)
        noteBadges = null
        invalidateFilteredSnapshot()
        feedHasContent = null
        idleAnimator = null
        feedBinding.itemsList.adapter = null
        latestLoadedState = null
        _feedBinding = null
        super.onDestroyView()
    }

    // //////////////////////////////////////////////////////////////////////////
    // Handling
    // //////////////////////////////////////////////////////////////////////////

    override fun showLoading() {
        val binding = _feedBinding ?: return
        feedHasContent = null
        showRefreshProgress(binding)
        super.showLoading()
        binding.itemsList.animate(true, 0)
        binding.swipeRefreshLayout.isRefreshing = false
    }

    override fun hideLoading() {
        val binding = _feedBinding ?: return
        feedHasContent = true
        super.hideLoading()
        binding.itemsList.animate(true, 0)
        binding.refreshRootView.animate(true, 200)
        if (latestLoadedState?.progress == null) hideRefreshProgress(binding)
        binding.swipeRefreshLayout.isRefreshing = false
    }

    override fun showEmptyState() {
        val binding = _feedBinding ?: return
        feedHasContent = false
        super.showEmptyState()
        binding.itemsList.animateHideRecyclerViewAllowingScrolling()
        binding.refreshRootView.animate(true, 200)
        if (latestLoadedState?.progress == null) hideRefreshProgress(binding)
        binding.swipeRefreshLayout.isRefreshing = false
    }

    override fun handleResult(result: FeedState) {
        when (result) {
            is FeedState.ProgressState -> handleProgressState(result)
            is FeedState.LoadedState -> handleLoadedState(result)
            is FeedState.ErrorState -> if (handleErrorState(result)) return
        }

        updateRefreshViewState()
        if (result is FeedState.LoadedState) {
            val currentState = viewModel.hasOlderCachedPage() to
                viewModel.hasNewerCachedPage()
            if (currentState != cachedPageMenuState) {
                cachedPageMenuState = currentState
                activity?.invalidateOptionsMenu()
            }
        }
    }

    override fun handleError() {
        val binding = _feedBinding ?: return
        feedHasContent = null
        invalidateFilteredSnapshot()
        updateFeedItems = true
        super.handleError()
        binding.itemsList.animateHideRecyclerViewAllowingScrolling()
        binding.refreshRootView.animate(false, 0)
        hideRefreshProgress(binding)
        binding.swipeRefreshLayout.isRefreshing = false
    }

    private fun handleProgressState(progressState: FeedState.ProgressState) {
        // Content and refresh progress coexist, including after recreating the view.
        if (!feedBinding.refreshProgressContainer.isVisible) showRefreshProgress(feedBinding)
        feedBinding.swipeRefreshLayout.isRefreshing = false

        val isIndeterminate = progressState.currentProgress < 0 ||
            progressState.maxProgress < 0
        feedBinding.feedRefreshProgressBar.isVisible = !isIndeterminate
        feedBinding.feedRefreshIndeterminateProgressBar.isVisible = isIndeterminate
        feedBinding.loadingChannelText.text = progressState.updateDescription
        feedBinding.loadingChannelText.isVisible = progressState.updateDescription.isNotBlank()
        feedBinding.loadingProgressText.isVisible = !isIndeterminate

        if (isIndeterminate) {
            feedBinding.feedRefreshIndeterminateProgressBar.contentDescription =
                if (progressState.progressMessage > 0) {
                    getString(progressState.progressMessage)
                } else {
                    getString(R.string.feed_notification_loading)
                }
        } else {
            val maxProgress = progressState.maxProgress.coerceAtLeast(1)
            val currentProgress = progressState.currentProgress.coerceIn(0, maxProgress)
            feedBinding.loadingProgressText.text = "$currentProgress / $maxProgress"
            feedBinding.feedRefreshProgressBar.max = maxProgress
            feedBinding.feedRefreshProgressBar.setProgressCompat(currentProgress, true)
            feedBinding.feedRefreshProgressBar.contentDescription =
                getString(R.string.feed_notification_loading) + " " +
                currentProgress + "/" + maxProgress
        }
    }

    private fun showRefreshProgress(binding: FragmentFeedBinding) {
        binding.itemsList.itemAnimator = null
        hideNewItemsLoaded(false)
        binding.feedFloatingRefresh.setImageResource(R.drawable.ic_close)
        binding.feedFloatingRefresh.contentDescription = getString(R.string.cancel_refresh)
        binding.refreshProgressContainer.isVisible = true
        FeedQuickFilterControls.update(binding, quickFilters)
        binding.cancelRefreshButton.isVisible = true
        binding.refreshRootView.isEnabled = false
        binding.cancelRefreshButton.isEnabled = true
        updateRefreshControls()
    }

    private fun hideRefreshProgress(binding: FragmentFeedBinding) {
        if (!binding.refreshProgressContainer.isVisible) return
        binding.itemsList.itemAnimator = idleAnimator
        binding.feedFloatingRefresh.isEnabled = true
        binding.feedFloatingRefresh.setImageResource(R.drawable.ic_refresh)
        binding.feedFloatingRefresh.contentDescription = getString(R.string.local_media_refresh)
        binding.cancelRefreshButton.isEnabled = false
        binding.refreshRootView.isEnabled = true
        binding.refreshProgressContainer.isVisible = false
        binding.cancelRefreshButton.isVisible = false
        FeedQuickFilterControls.update(binding, quickFilters)
        updateRefreshControls()
    }

    private fun updateRefreshControls() {
        val binding = _feedBinding ?: return
        val preferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val floating = preferences.getBoolean(getString(R.string.feed_floating_refresh_key), false)
        FeedRefreshControls.update(binding, floating, preferences.getBoolean(getString(R.string.feed_pull_to_refresh_key), true))
        binding.itemsList.setPadding(
            binding.itemsList.paddingLeft,
            binding.itemsList.paddingTop,
            binding.itemsList.paddingRight,
            glassBottomInset + if (floating) resources.getDimensionPixelSize(R.dimen.feed_floating_refresh_bottom_padding) else 0
        )
    }

    private fun showInfoItemDialog(item: StreamItem) {
        val context = context
        val activity: Activity? = getActivity()
        if (context == null || context.resources == null || activity == null) return

        val builder = InfoItemDialog.Builder(
            activity,
            context,
            this,
            item.streamWithState.stream.toStreamInfoItem()
        ).addEntry(
            StreamDialogEntry(R.string.stream_select) { _, selected ->
                streamSelection?.start(selected)
            }
        )
        // A watched video remains watched; only an independently seen video can be toggled.
        if (!item.isWatched && !IncognitoMode.isEnabled(context)) {
            val previouslySeen = seenStore?.isSeen(item.seenIdentity) == true
            builder.addEntry(
                StreamDialogEntry(
                    if (previouslySeen) R.string.feed_mark_unseen else R.string.feed_mark_seen
                ) { _, _ ->
                    val store = seenStore
                    if (store != null && store.update(item.seenIdentity, !previouslySeen)) {
                        store.flush()
                        if (_feedBinding != null) {
                            val position = (0 until groupAdapter.itemCount).firstOrNull { index ->
                                (groupAdapter.getItem(index) as? StreamItem)?.seenIdentity == item.seenIdentity
                            }
                            if (position != null) {
                                (groupAdapter.getItem(position) as? StreamItem)?.isSeen = !previouslySeen
                                groupAdapter.notifyItemChanged(position)
                            }
                        }
                    }
                }
            )
        }
        builder.create().show()
    }

    private val listenerStreamItem = object : OnItemClickListener, OnItemLongClickListener {
        override fun onItemClick(item: Item<*>, view: View) {
            if (item is StreamItem) {
                val stream = item.streamWithState.stream
                if (streamSelection?.toggleIfActive(stream.toStreamInfoItem()) == true) {
                    return
                }
                if (stream.requiresMembership) {
                    MembersOnlyContentHelper.showExplanation(requireContext())
                    return
                }
                if (
                    ServiceHelper.isYoutubeMusicMode(requireContext()) &&
                    stream.serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID
                ) {
                    feedPreview?.stop()
                    NavigationHelper.playOnBackgroundPlayer(
                        requireContext(),
                        SinglePlayQueue(stream.toStreamInfoItem()),
                        true
                    )
                    return
                }
                NavigationHelper.openVideoDetailFragment(
                    requireContext(),
                    fm,
                    stream.serviceId,
                    stream.url,
                    stream.title,
                    feedPreview?.takeQueue(stream),
                    false
                )
            }
        }

        override fun onItemLongClick(item: Item<*>, view: View): Boolean {
            if (item is StreamItem) {
                if (streamSelection?.toggleIfActive(
                        item.streamWithState.stream.toStreamInfoItem()
                    ) == true
                ) {
                    return true
                }
                showInfoItemDialog(item)
                return true
            }
            return false
        }
    }

    private fun openUploaderChannel(channel: ChannelInfoItem) {
        try {
            NavigationHelper.openChannelFragment(
                fm,
                channel.serviceId,
                channel.url,
                channel.name
            )
        } catch (error: Exception) {
            ErrorUtil.showUiErrorSnackbar(this, "Opening channel fragment", error)
        }
    }

    @SuppressLint("StringFormatMatches")
    private fun handleLoadedState(loadedState: FeedState.LoadedState) {
        val previousState = latestLoadedState
        latestLoadedState = loadedState
        if (loadedState.progress != null) {
            handleProgressState(loadedState.progress)
        } else {
            hideRefreshProgress(feedBinding)
        }
        if (updateFeedItems || previousState?.items !== loadedState.items ||
            previousState?.highlightAfter != loadedState.highlightAfter ||
            previousState?.refreshCompletion !== loadedState.refreshCompletion
        ) {
            updateFeedItems = false
            showFilteredFeedItems(loadedState, true)
        }

        // The playlist cache is populated by a named group refresh, independently of channel freshness.
        feedBinding.loadGroupPlaylists.isVisible = loadedState.playlistStatus.pending > 0 && loadedState.progress == null
        feedBinding.hiddenGroupPlaylists.isVisible = loadedState.playlistStatus.hidden > 0

        val feedsNotLoaded = loadedState.notLoadedCount > 0
        feedBinding.refreshSubtitleText.isVisible = feedsNotLoaded
        if (feedsNotLoaded) {
            feedBinding.refreshSubtitleText.text = getString(
                R.string.feed_subscription_not_loaded_count_details,
                loadedState.notLoadedCount
            )
            feedBinding.refreshSubtitleText.isClickable = true
            feedBinding.refreshSubtitleText.isFocusable = true
        } else {
            feedBinding.refreshSubtitleText.isClickable = false
            feedBinding.refreshSubtitleText.isFocusable = false
        }

        if (loadedState.itemsErrors.isNotEmpty() && previousState?.itemsErrors != loadedState.itemsErrors) {
            // ignore errors if they have already been handled for the current update
            handleItemsErrors(loadedState.itemsErrors)
        }
        oldestSubscriptionUpdate = loadedState.oldestUpdate
    }

    private fun showNotLoadedSubscriptions() {
        val loadedState = latestLoadedState ?: return
        val failedIds = FeedFailureDetails.subscriptionIds(loadedState.itemsErrors)
        if (failedIds.isEmpty()) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.feed_not_loaded_details_title)
                .setNeutralButton(R.string.feed_attention_review) { _, _ -> reviewSubscriptions() }
                .setMessage(R.string.feed_not_loaded_details_unavailable)
                .setPositiveButton(R.string.ok, null)
                .show()
            return
        }

        val context = requireContext().applicationContext
        val profile = ProfileManager.getActiveProfileId(context)
        disposables.add(
            Single.fromCallable {
                val dao = NewPipeDatabase.getInstance(context).subscriptionDAO()
                failedIds.mapNotNull { id ->
                    runCatching { dao.getSubscriptionForProfile(profile, id) }.getOrNull()
                }
            }
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                    { subscriptions ->
                        if (!isAdded || _feedBinding == null || ProfileManager.getActiveProfileId(context) != profile) {
                            return@subscribe
                        }
                        showFailedSubscriptionsDialog(subscriptions)
                    },
                    { error ->
                        Log.e(TAG, "Unable to load failed subscriptions", error)
                        ErrorUtil.showUiErrorSnackbar(
                            this,
                            "Loading failed subscription details",
                            error
                        )
                    }
                )
        )
    }

    private fun showFailedSubscriptionsDialog(subscriptions: List<SubscriptionEntity>) {
        if (subscriptions.isEmpty()) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.feed_not_loaded_details_title)
                .setNeutralButton(R.string.feed_attention_review) { _, _ -> reviewSubscriptions() }
                .setMessage(R.string.feed_not_loaded_details_unavailable)
                .setPositiveButton(R.string.ok, null)
                .show()
            return
        }

        val ordered = subscriptions.sortedBy { it.name.orEmpty().lowercase() }
        val labels = ordered.map(::failedSubscriptionLabel).toTypedArray()

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.feed_not_loaded_details_title)
            .setPositiveButton(R.string.feed_attention_review) { _, _ -> reviewSubscriptions() }
            .setItems(labels) { dialog, which ->
                val subscription = ordered[which]
                dialog.dismiss()
                try {
                    NavigationHelper.openChannelFragment(
                        fm,
                        subscription.serviceId,
                        subscription.url.orEmpty(),
                        failedSubscriptionLabel(subscription)
                    )
                } catch (error: Exception) {
                    ErrorUtil.showUiErrorSnackbar(
                        this,
                        "Opening failed subscription",
                        error
                    )
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun failedSubscriptionLabel(subscription: SubscriptionEntity): String {
        return subscription.name
            ?.takeIf { it.isNotBlank() }
            ?: subscription.url.orEmpty()
    }

    private fun showFilteredFeedItems(
        loadedState: FeedState.LoadedState,
        restoreListState: Boolean
    ) {
        if (_feedBinding == null) return

        val context = requireContext()
        val applicationContext = context.applicationContext
        val itemVersion = when (getItemViewMode(context)) {
            ItemViewMode.GRID -> StreamItem.ItemVersion.GRID
            ItemViewMode.CARD -> StreamItem.ItemVersion.CARD
            else -> StreamItem.ItemVersion.NORMAL
        }
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val hideMembersOnly = shouldHideMembersOnlyInFeed(
            MembersOnlyContentHelper.shouldHide(context),
            preferences.getBoolean(
                getString(R.string.feed_show_members_only_items_key),
                DEFAULT_SHOW_MEMBERS_ONLY_IN_FEED
            )
        )
        val thresholdTime = readFeedCutoffDate(preferences)
            ?.atStartOfDay(ZoneId.systemDefault())
            ?.toOffsetDateTime()
        val shownStreamCategories = buildSet {
            if (preferences.getBoolean(getString(R.string.feed_show_live_items_key), true)) add(StreamListFilter.LIVE)
            if (preferences.getBoolean(getString(R.string.feed_show_video_items_key), true)) add(StreamListFilter.VIDEOS)
            if (preferences.getBoolean(getString(R.string.feed_show_shorts_items_key), true)) add(StreamListFilter.SHORTS)
            if (viewModel.getShowFutureItemsFromPreferences()) add(StreamListFilter.UPCOMING)
        }
        val selection = quickFilters.selection(selectedStreamFilters)
        val showWatched = viewModel.getShowPlayedItemsFromPreferences()
        val showPartiallyWatched = viewModel.getShowPartiallyPlayedItemsFromPreferences()
        val itemFilter = FeedItemFilter(selection, shownStreamCategories, showWatched, showPartiallyWatched, hideMembersOnly, thresholdTime)
        val query = contextualSearchQuery
        val hidden = if (groupId == FeedGroupEntity.GROUP_ALL_ID) {
            HiddenFeedVideos.read(applicationContext, quickFilters.profileId)
        } else {
            emptySet()
        }
        val currentSeenStore = seenStore
        val byRelevance = viewModel.getSortMode() == FeedSortMode.RELEVANCE
        val request = ++relevanceSortRequest
        relevanceSortDisposable?.dispose()
        relevanceSortDisposable = null

        // Filtering thousands of cached videos and their contextual search terms must
        // not block tab transitions, list scrolling, or playback controls.
        relevanceSortDisposable = Single.fromCallable {
            val blockingRules = ContentBlockingHelper.getRules(
                applicationContext,
                ContentBlockingHelper.Target.SUBSCRIPTIONS
            )
            val streamFilteredItems = loadedState.items.filter { item ->
                val stream = item.streamWithState.stream
                itemFilter.matches(item.streamWithState, blockingRules) &&
                    (hidden.isEmpty() || FeedSeenLedger.identity(stream.serviceId, stream.url) !in hidden)
            }
            val searchedItems = ContextualSearchHelper.filter(
                streamFilteredItems,
                query
            ) { item ->
                val stream = item.streamWithState.stream
                arrayOf(stream.title, stream.uploader)
            }
            val orderedItems = if (byRelevance) {
                val rankingItems = searchedItems.map { it.streamWithState.stream.toStreamInfoItem() }
                val relevanceOrder = LocalRecommendations.relevanceOrder(applicationContext, rankingItems)
                if (relevanceOrder.isEmpty()) {
                    searchedItems
                } else {
                    searchedItems.sortedBy { item ->
                        val stream = item.streamWithState.stream
                        relevanceOrder["${stream.serviceId}:${stream.url}"] ?: Int.MAX_VALUE
                    }
                }
            } else {
                searchedItems
            }
            // Preparing immutable Groupie items here avoids another full-list copy
            // on the UI thread; UI controllers are still attached on the main thread.
            orderedItems.map { item ->
                val highlighted = loadedState.highlightAfter?.let {
                    shouldHighlightFeedStream(item.streamWithState.stream, it)
                } == true
                item.copy(
                    itemVersion = itemVersion,
                    isHighlighted = highlighted,
                    isSeen = currentSeenStore?.isSeen(item.seenIdentity) == true
                )
            }
        }
            .subscribeOn(Schedulers.computation())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe(
                { preparedItems ->
                    if (request == relevanceSortRequest && _feedBinding != null) {
                        relevanceSortDisposable = null
                        applyFilteredFeedItems(loadedState, restoreListState, preparedItems)
                    }
                },
                { error ->
                    Log.e(TAG, "Unable to filter subscription feed", error)
                    if (request == relevanceSortRequest && _feedBinding != null) {
                        relevanceSortDisposable = null
                        // Do not show unfiltered data after a filtering error:
                        // blocked items or excluded categories could become visible.
                        showError(ErrorInfo(error, UserAction.REQUESTED_FEED, "Filtering feed"))
                    }
                }
            )
    }

    private fun applyFilteredFeedItems(
        loadedState: FeedState.LoadedState,
        restoreListState: Boolean,
        preparedItems: List<StreamItem>
    ) {
        preparedItems.forEach { displayItem ->
            displayItem.noteBadges = noteBadges
            displayItem.previewController = feedPreview?.let { WeakReference(it) }
            displayItem.quickAddController = feedQuickAdd?.let { WeakReference(it) }
            displayItem.onUploaderSelected = ::openUploaderChannel
        }

        val completion = loadedState.refreshCompletion
        val filterRequest = relevanceSortRequest
        // Groupie keeps the listener weakly. Keep it alive only for the latest submission.
        val listener = object : OnAsyncUpdateListener {
            override fun onUpdateComplete() {
                if (pendingListUpdate !== this || filterRequest != relevanceSortRequest) return
                // New rows or changed ordering invalidate positions tracked for the last drag.
                stopTrackingSeenScroll()
                pendingListUpdate = null
                displayedFeedState = loadedState
                displayedFilterRequest = filterRequest
                streamSelection?.refresh()
                if (latestLoadedState?.refreshCompletion === completion &&
                    completion?.announceIfNew(preparedItems) == true
                ) {
                    showNewItemsLoaded()
                }
                continueSparseResultsWhenReady(loadedState, preparedItems.size, filterRequest)
            }
        }
        pendingListUpdate = listener
        groupAdapter.updateAsync(preparedItems, false, listener)

        if (restoreListState) {
            listState?.run {
                feedBinding.itemsList.layoutManager?.onRestoreInstanceState(listState)
                listState = null
            }
        }

        setEmptyStateMessage(
            if (ContextualSearchHelper.isActive(contextualSearchQuery) ||
                quickFilters.selection(selectedStreamFilters).isActive
            ) {
                R.string.search_no_results
            } else {
                R.string.empty_list_subtitle
            }
        )
        if (feedHasContent != preparedItems.isNotEmpty()) {
            if (preparedItems.isEmpty()) showEmptyState() else hideLoading()
        }
    }

    private fun continueSparseResultsWhenReady(loadedState: FeedState.LoadedState, visibleCount: Int, filterRequest: Long) {
        val binding = _feedBinding ?: return
        fun continueIfCurrent(canScroll: Boolean) {
            if (_feedBinding !== binding || !isResumed || filterRequest != relevanceSortRequest || pendingListUpdate != null) return
            viewModel.continueSparseResults(loadedState, visibleCount, canScroll)
        }
        if (visibleCount == 0) {
            // The initially empty list can still be GONE, so it may never receive a layout.
            continueIfCurrent(false)
        } else {
            binding.itemsList.doOnLayout { list ->
                continueIfCurrent(list.canScrollVertically(-1) || list.canScrollVertically(1))
            }
        }
    }

    override fun setContextualSearchQuery(query: String) {
        val normalized = ContextualSearchHelper.normalizeQuery(query)
        if (contextualSearchQuery == normalized) return
        contextualSearchQuery = normalized
        restartFilteredPagination()
    }

    private fun handleErrorState(errorState: FeedState.ErrorState): Boolean {
        return if (errorState.error == null) {
            hideLoading()
            false
        } else {
            showError(ErrorInfo(errorState.error, UserAction.REQUESTED_FEED, "Loading feed"))
            true
        }
    }

    private fun reviewSubscriptions() {
        if (isAdded && view != null && !fm.isStateSaved) {
            NavigationHelper.openSubscriptionAttention(fm, ProfileManager.getActiveProfileId(requireContext()))
        }
    }

    private fun handleItemsErrors(errors: List<Throwable>) {
        val count = FeedFailureDetails.subscriptionIds(errors).size
        if (count > 0) {
            Snackbar.make(
                feedBinding.root,
                resources.getQuantityString(R.plurals.feed_attention_summary, count, count),
                Snackbar.LENGTH_LONG
            ).setAction(R.string.feed_attention_review) { reviewSubscriptions() }.show()
        }
        val other = errors.filterNot { it is FeedLoadService.RequestException }
        if (other.isNotEmpty()) {
            ErrorUtil.showSnackbar(this, ErrorInfo(other, UserAction.REQUESTED_FEED, ""))
        }
    }

    private fun updateRelativeTimeViews() {
        updateRefreshViewState()
        groupAdapter.notifyItemRangeChanged(
            0,
            groupAdapter.itemCount,
            StreamItem.UPDATE_RELATIVE_TIME
        )
    }

    private fun updateRefreshViewState() {
        feedBinding.refreshText.text = getString(
            R.string.feed_oldest_subscription_update,
            oldestSubscriptionUpdate?.let { Localization.relativeTime(it) } ?: "—"
        )
    }

    private fun showNewItemsLoaded() {
        tryGetNewItemsLoadedButton()?.clearAnimation()
        tryGetNewItemsLoadedButton()
            ?.slideUp(
                250L,
                delay = 100,
                execOnEnd = {
                    // Disabled animations would result in immediately hiding the button
                    // after it showed up
                    // Context can be null in some cases, so we have to make sure it is not null in
                    // order to avoid a NullPointerException
                    context?.let {
                        if (DeviceUtils.hasAnimationsAnimatorDurationEnabled(it)) {
                            // Hide the new items button after 10s
                            hideNewItemsLoaded(true, 10000)
                        }
                    }
                }
            )
    }

    private fun hideNewItemsLoaded(animate: Boolean, delay: Long = 0) {
        tryGetNewItemsLoadedButton()?.clearAnimation()
        if (animate) {
            tryGetNewItemsLoadedButton()?.animate(
                false,
                200,
                delay = delay,
                execOnEnd = {
                    // Make the layout invisible so that the onScroll toTop method
                    // only does necessary work
                    tryGetNewItemsLoadedButton()?.isVisible = false
                }
            )
        } else {
            tryGetNewItemsLoadedButton()?.isVisible = false
        }
    }

    /**
     * The view/button can be disposed/set to null under certain circumstances.
     * E.g. when the animation is still in progress but the view got destroyed.
     * This method is a helper for such states and can be used in affected code blocks.
     */
    private fun tryGetNewItemsLoadedButton(): Button? {
        return _feedBinding?.newItemsLoadedButton
    }

    // /////////////////////////////////////////////////////////////////////////
    // Load Service Handling
    // /////////////////////////////////////////////////////////////////////////

    override fun doInitialLoadLogic() {}

    override fun reloadContent() = refreshFeed(ignoreOutdatedThreshold = false)

    private fun refreshFeed(ignoreOutdatedThreshold: Boolean) {
        hideNewItemsLoaded(false)
        val selectedContent = quickFilters.selection(selectedStreamFilters).contentFilters
        val upcomingRequested = if (selectedContent.isEmpty()) {
            viewModel.getShowFutureItemsFromPreferences()
        } else {
            StreamListFilter.UPCOMING in selectedContent
        }
        getActivity()?.startService(
            FeedLoadService.createLoadIntent(
                requireContext(),
                groupId,
                FeedScope.forFeeds(requireContext()),
                ignoreOutdatedThreshold
            ).putExtra(FeedLoadService.EXTRA_UPCOMING_REQUESTED, upcomingRequested)
        )
        listState = null
    }

    companion object {
        const val KEY_GROUP_ID = "ARG_GROUP_ID"
        const val KEY_GROUP_NAME = "ARG_GROUP_NAME"
        internal const val DEFAULT_SHOW_MEMBERS_ONLY_IN_FEED = true
        private const val STREAM_FILTER_PREF_PREFIX = "feed_stream_filter_"

        internal fun streamFilterPreferenceKey(groupId: Long): String = "$STREAM_FILTER_PREF_PREFIX$groupId"

        internal fun restoreStreamFilter(storedValue: String?): StreamListFilter = storedValue?.let { value ->
            runCatching { StreamListFilter.valueOf(value) }.getOrDefault(StreamListFilter.NONE)
        } ?: StreamListFilter.NONE

        internal fun shouldHideMembersOnlyInFeed(
            hideMembersOnlyGlobally: Boolean,
            showMembersOnlyInFeed: Boolean
        ): Boolean = hideMembersOnlyGlobally || !showMembersOnlyInFeed

        @JvmStatic
        fun newInstance(groupId: Long = FeedGroupEntity.GROUP_ALL_ID, groupName: String? = null): FeedFragment {
            val feedFragment = FeedFragment()
            feedFragment.arguments = bundleOf(KEY_GROUP_ID to groupId, KEY_GROUP_NAME to groupName)
            return feedFragment
        }
    }
}
