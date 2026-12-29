package org.schabi.newpipe.local.subscription

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Parcelable
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.SubMenu
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.core.view.doOnNextLayout
import androidx.lifecycle.ViewModelProvider
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.GridLayoutManager
import com.evernote.android.state.State
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.xwray.groupie.Group
import com.xwray.groupie.GroupAdapter
import com.xwray.groupie.Section
import com.xwray.groupie.viewbinding.GroupieViewHolder
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity.Companion.GROUP_ALL_ID
import org.schabi.newpipe.database.feed.model.FeedGroupEntity.Companion.GROUP_UNGROUPED_ID
import org.schabi.newpipe.database.feed.model.FeedGroupEntity.Companion.isVirtualGroup
import org.schabi.newpipe.database.subscription.NotificationMode
import org.schabi.newpipe.databinding.FeedItemCarouselBinding
import org.schabi.newpipe.databinding.FragmentSubscriptionBinding
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.error.UserAction
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.fragments.BaseStateFragment
import org.schabi.newpipe.ktx.animate
import org.schabi.newpipe.local.feed.SavedSearchFeedManager
import org.schabi.newpipe.local.history.ListFastScroller
import org.schabi.newpipe.local.search.ContextualSearchHelper
import org.schabi.newpipe.local.search.ContextualSearchable
import org.schabi.newpipe.local.subscription.SubscriptionViewModel.SubscriptionState
import org.schabi.newpipe.local.subscription.dialog.FeedExclusionsDialog
import org.schabi.newpipe.local.subscription.dialog.FeedGroupDialog
import org.schabi.newpipe.local.subscription.dialog.FeedGroupReorderDialog
import org.schabi.newpipe.local.subscription.item.ChannelItem
import org.schabi.newpipe.local.subscription.item.FeedGroupAddNewGridItem
import org.schabi.newpipe.local.subscription.item.FeedGroupAddNewItem
import org.schabi.newpipe.local.subscription.item.FeedGroupCardGridItem
import org.schabi.newpipe.local.subscription.item.FeedGroupCardItem
import org.schabi.newpipe.local.subscription.item.FeedGroupCarouselItem
import org.schabi.newpipe.local.subscription.item.FeedGroupImportGridItem
import org.schabi.newpipe.local.subscription.item.FeedGroupImportItem
import org.schabi.newpipe.local.subscription.item.GroupsHeader
import org.schabi.newpipe.local.subscription.item.ImportSubscriptionsHintPlaceholderItem
import org.schabi.newpipe.local.subscription.item.SearchNoResultsPlaceholderItem
import org.schabi.newpipe.local.subscription.item.SubscriptionChannelsHeader
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.GridLayoutManagerHelper
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.OnClickGesture
import org.schabi.newpipe.util.ServiceHelper

class SubscriptionFragment : BaseStateFragment<SubscriptionState>(), ContextualSearchable, SubscriptionNavigationActions {
    private var _binding: FragmentSubscriptionBinding? = null
    private val binding get() = _binding!!

    private lateinit var viewModel: SubscriptionViewModel
    private lateinit var activeProfileId: String
    private lateinit var attentionActions: SubscriptionAttentionActions
    private var attentionTargets = emptyMap<Long, SubscriptionViewModel.AttentionTarget>()
    private lateinit var channelActions: SubscriptionChannelActions
    private lateinit var bulkActions: SubscriptionBulkActions
    private lateinit var feedMuteActions: SubscriptionFeedMuteActions
    private lateinit var groupActions: SubscriptionGroupActions
    private lateinit var groupMembershipActions: SubscriptionGroupMembershipActions
    private lateinit var subscriptionManager: SubscriptionManager
    private lateinit var importExportHelper: SubscriptionsImportExportHelper
    private lateinit var savedSearchFeedManager: SavedSearchFeedManager
    private val disposables: CompositeDisposable = CompositeDisposable()

    private val groupAdapter = GroupAdapter<GroupieViewHolder<FeedItemCarouselBinding>>()
    private lateinit var carouselAdapter: GroupAdapter<GroupieViewHolder<FeedItemCarouselBinding>>
    private lateinit var feedGroupsCarousel: FeedGroupCarouselItem
    private lateinit var feedGroupsSortMenuItem: GroupsHeader
    private lateinit var feedGroupsSection: Section
    private var feedGroupsCollapsed = false
    private val subscriptionsSection = Section()
    private lateinit var subscriptionsHeader: SubscriptionChannelsHeader
    private lateinit var subscriptionsContainer: SubscriptionChannelsSection
    private var contextualSearchQuery = ""
    private var availableServiceIds: List<Int>? = null
    private var serviceFilterDialog: AlertDialog? = null
    private var groupLayoutDialog: AlertDialog? = null
    private var sortingEnabled = false
    private var sortController: SubscriptionSortController? = null
    private var bulkUnsubscribeMenuItem: MenuItem? = null
    private var addToGroupsMenuItem: MenuItem? = null
    private var removeFromGroupsMenuItem: MenuItem? = null
    private var notificationMenuItem: MenuItem? = null
    private var notificationDialog: AlertDialog? = null
    private var updatingNotifications = false
    private var muteFeedsMenuItem: MenuItem? = null
    private var unmuteFeedsMenuItem: MenuItem? = null
    private var pendingBrowseAnchor: SubscriptionScrollAnchor? = null
    private var fastScroller: ListFastScroller? = null
    private var floatingActions: SubscriptionFloatingActions? = null
    private var interfacePreferences: SharedPreferences? = null
    private var importShortcutKey: String? = null
    private var actionsStyleKey: String? = null
    private val interfacePreferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == context?.getString(R.string.current_service_key)) {
            val currentBinding = _binding ?: return@OnSharedPreferenceChangeListener
            currentBinding.itemsList.post {
                if (_binding === currentBinding && context != null && selectedServiceId == SubscriptionServiceFilter.FOLLOW_SELECTED) {
                    itemsListState = null
                    pendingBrowseAnchor = null
                    serviceFilterDialog?.dismiss()
                    bulkActions.close()
                    groupMembershipActions.close()
                    updateServiceFilterHeader()
                    activity.invalidateOptionsMenu()
                }
            }
        }
        if (key == null || key == importShortcutKey || key == actionsStyleKey ||
            key == context?.getString(R.string.search_button_behavior_key)
        ) {
            val currentBinding = _binding ?: return@OnSharedPreferenceChangeListener
            currentBinding.itemsList.post {
                if (_binding === currentBinding && context != null) {
                    updateGroupShortcuts()
                    updateFloatingActions()
                    actionsHost()?.notifySubscriptionActionsChanged()
                }
            }
        }
    }

    @State
    @JvmField
    var itemsListState: Parcelable? = null

    @State
    @JvmField
    var feedGroupsCarouselState: Parcelable? = null

    @State
    @JvmField
    var attentionOnly = false

    @State
    @JvmField
    var selectedServiceId: Int = SubscriptionServiceFilter.FOLLOW_SELECTED

    @State
    @JvmField
    var serviceFilterProfileId: String? = null

    init {
        setHasOptionsMenu(true)
    }

    // /////////////////////////////////////////////////////////////////////////
    // Fragment LifeCycle
    // /////////////////////////////////////////////////////////////////////////

    override fun onAttach(context: Context) {
        super.onAttach(context)
        activeProfileId = ProfileManager.getActiveProfileId(context)
        feedGroupsCollapsed = PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(SubscriptionGroupsCollapse.key(activeProfileId), false)
        subscriptionManager = SubscriptionManager(context, activeProfileId)
        channelActions = SubscriptionChannelActions(this, subscriptionManager)
        bulkActions = SubscriptionBulkActions(this, subscriptionManager)
        feedMuteActions = SubscriptionFeedMuteActions(this, subscriptionManager, activeProfileId)
        groupActions = SubscriptionGroupActions(this, subscriptionManager)
        groupMembershipActions = SubscriptionGroupMembershipActions(this, activeProfileId)
        importExportHelper = SubscriptionsImportExportHelper(this)
        savedSearchFeedManager = SavedSearchFeedManager(context, activeProfileId)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_subscription, container, false)
    }

    override fun onResume() {
        super.onResume()
        updateFloatingActions()
        actionsHost()?.notifySubscriptionActionsChanged()
    }

    override fun onPause() {
        super.onPause()
        updateFloatingActions(active = false)
        itemsListState = binding.itemsList.layoutManager?.onSaveInstanceState()
        feedGroupsCarouselState = feedGroupsCarousel.onSaveInstanceState()
    }

    override fun onDestroyView() {
        interfacePreferences?.unregisterOnSharedPreferenceChangeListener(interfacePreferenceListener)
        interfacePreferences = null
        importShortcutKey = null
        actionsStyleKey = null
        floatingActions?.dispose()
        floatingActions = null
        if (::attentionActions.isInitialized) attentionActions.close()
        attentionTargets = emptyMap()
        channelActions.close()
        bulkActions.close()
        feedMuteActions.close()
        notificationDialog?.dismiss()
        notificationDialog = null
        notificationMenuItem = null
        groupActions.close()
        groupMembershipActions.close()
        serviceFilterDialog?.dismiss()
        serviceFilterDialog = null
        groupLayoutDialog?.dismiss()
        groupLayoutDialog = null
        availableServiceIds = null
        sortController?.close()
        sortController = null
        bulkUnsubscribeMenuItem = null
        addToGroupsMenuItem = null
        removeFromGroupsMenuItem = null
        muteFeedsMenuItem = null
        unmuteFeedsMenuItem = null
        pendingBrowseAnchor = null
        fastScroller?.close()
        fastScroller = null
        super.onDestroyView()
        _binding = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("subscription_sort_enabled", sortingEnabled)
        outState.putString("subscription_sort_profile", activeProfileId)
        sortController?.saveState(outState)
    }

    override fun onDestroy() {
        super.onDestroy()
        disposables.dispose()
    }

    // ////////////////////////////////////////////////////////////////////////
    // Menu
    // ////////////////////////////////////////////////////////////////////////

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)

        activity.supportActionBar?.setDisplayShowTitleEnabled(true)
        activity.supportActionBar?.setTitle(R.string.tab_subscriptions)

        setClickListenerToMenuItem(menu.add(R.string.saved_search_feeds)) {
            showSavedSearchFeedsDialog()
        }.setIcon(R.drawable.ic_search)
        // Saved searches are readable without entering subscription management.
        if (!sortingEnabled) {
            bulkUnsubscribeMenuItem = null
            addToGroupsMenuItem = null
            removeFromGroupsMenuItem = null
            notificationMenuItem = null
            muteFeedsMenuItem = null
            unmuteFeedsMenuItem = null
            buildGridColumnsMenu(menu)
            setClickListenerToMenuItem(menu.add(R.string.subscriptions_activity_title)) {
                bulkActions.showActivity(contextualSearchQuery, selectedServiceId, attentionOnly)
            }
            return
        }

        bulkUnsubscribeMenuItem = setClickListenerToMenuItem(menu.add(R.string.subscription_bulk_unsubscribe)) {
            bulkActions.confirm(sortController?.selectedChannels().orEmpty(), selectedServiceId)
        }
        addToGroupsMenuItem = setClickListenerToMenuItem(menu.add(R.string.subscription_groups_add)) {
            groupMembershipActions.showBulk(sortController?.selectedChannels().orEmpty(), add = true)
        }
        removeFromGroupsMenuItem = setClickListenerToMenuItem(menu.add(R.string.subscription_groups_remove)) {
            groupMembershipActions.showBulk(sortController?.selectedChannels().orEmpty(), add = false)
        }
        notificationMenuItem = setClickListenerToMenuItem(menu.add(R.string.selected_channel_notifications)) {
            showNotificationActions()
        }
        muteFeedsMenuItem = setClickListenerToMenuItem(menu.add(R.string.feed_mute_selected)) {
            feedMuteActions.set(sortController?.selectedChannels().orEmpty(), muted = true)
        }
        unmuteFeedsMenuItem = setClickListenerToMenuItem(menu.add(R.string.feed_unmute_selected)) {
            feedMuteActions.set(sortController?.selectedChannels().orEmpty(), muted = false)
        }
        updateUnsubscribeAction()

        if (SubscriptionServiceFilter.scope(requireContext(), selectedServiceId).serviceId == org.schabi.newpipe.extractor.ServiceList.Podcasts.serviceId) {
            setClickListenerToMenuItem(menu.add(R.string.podcast_add)) {
                PodcastUrlDialog.showDialog(parentFragmentManager, activeProfileId)
            }.setIcon(R.drawable.ic_podcasts)
        }
        setClickListenerToMenuItem(menu.add(R.string.feed_exclusions_title)) {
            FeedExclusionsDialog.newInstance(activeProfileId).show(parentFragmentManager, "feed_exclusions")
        }
        setClickListenerToMenuItem(menu.add(R.string.muted_feed_channels_title)) {
            FeedExclusionsDialog.newMutedInstance(activeProfileId).show(parentFragmentManager, "muted_feed_channels")
        }
        val order = SubscriptionOrderPreferences(requireContext(), activeProfileId)
        val submenu = menu.addSubMenu(R.string.subscription_display_order)
        SubscriptionOrderPreferences.Mode.entries.forEach { mode ->
            submenu.add(mode.label).apply {
                isCheckable = true
                isChecked = order.get() == mode
                setOnMenuItemClickListener {
                    order.set(mode)
                    // Alphabetical order is a browsing projection; retain the manual layout.
                    if (mode != SubscriptionOrderPreferences.Mode.MANUAL) toggleSorting()
                    activity.invalidateOptionsMenu()
                    true
                }
            }
        }
        setClickListenerToMenuItem(menu.add(R.string.subscription_separator_add)) {
            sortController?.editSeparator()
        }
        setClickListenerToMenuItem(menu.add(R.string.subscription_editor_muted_bottom)) {
            sortController?.moveMutedChannelsToBottom()
        }
        buildImportExportMenu(menu)
    }

    private fun showSavedSearchFeedsDialog() {
        disposables.add(
            savedSearchFeedManager.getAll()
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                    { feeds ->
                        if (feeds.isEmpty()) {
                            Toast.makeText(
                                requireContext(),
                                R.string.no_saved_search_feeds,
                                Toast.LENGTH_LONG
                            ).show()
                            return@subscribe
                        }

                        val labels = feeds.map { feed ->
                            getString(
                                R.string.saved_search_feed_item,
                                feed.name,
                                feed.query
                            )
                        }.toTypedArray()
                        MaterialAlertDialogBuilder(requireContext())
                            .setTitle(R.string.saved_search_feeds)
                            .setItems(labels) { _, index ->
                                NavigationHelper.openSavedSearchFeed(fm, feeds[index])
                            }
                            .setNegativeButton(R.string.cancel, null)
                            .show()
                    },
                    {
                        Toast.makeText(
                            requireContext(),
                            R.string.saved_search_feed_load_failed,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                )
        )
    }

    private fun buildGridColumnsMenu(menu: Menu) {
        if (!SubscriptionViewModel.shouldUseGridForSubscription(requireContext())) return

        val submenu = menu.addSubMenu(R.string.grid_columns)
        SubscriptionGridColumns.presets.forEach { columns ->
            val label = if (columns == SubscriptionGridColumns.AUTO) {
                getString(R.string.auto)
            } else {
                columns.toString()
            }
            addMenuItemToSubmenu(submenu, label) {
                SubscriptionGridColumns.set(requireContext(), columns)
                applySubscriptionLayout()
                if (::feedGroupsCarousel.isInitialized) {
                    feedGroupsCarousel.notifyChanged(
                        FeedGroupCarouselItem.PAYLOAD_UPDATE_GRID_COLUMNS
                    )
                }
            }
        }
    }

    private fun buildImportExportMenu(menu: Menu) {
        // -- Import --
        val importSubMenu = menu.addSubMenu(R.string.import_from)

        addMenuItemToSubmenu(importSubMenu, R.string.subscriptions_json) { importExportHelper.onImportPreviousSelected() }
            .setIcon(R.drawable.ic_backup)

        addMenuItemToSubmenu(importSubMenu, R.string.podcast_opml) { importExportHelper.onImportPodcastsSelected() }
            .setIcon(R.drawable.ic_rss_feed)

        // File transfers are available even when the Podcasts provider is hidden.
        for (service in ServiceHelper.getVisibleServices(requireContext())) {
            if (service.serviceId == ServiceList.Podcasts.serviceId) continue
            val subscriptionExtractor = service.subscriptionExtractor ?: continue

            val supportedSources = subscriptionExtractor.supportedSources
            if (supportedSources.isEmpty()) continue

            addMenuItemToSubmenu(importSubMenu, service.serviceInfo.name) {
                onImportFromServiceSelected(service.serviceId)
            }
                .setIcon(ServiceHelper.getIconDrawable(requireContext(), service.serviceId))
        }

        // -- Export --
        val exportSubMenu = menu.addSubMenu(R.string.export_to)

        addMenuItemToSubmenu(exportSubMenu, R.string.subscriptions_json) { importExportHelper.onExportSelected() }
            .setIcon(R.drawable.ic_save)
        addMenuItemToSubmenu(exportSubMenu, R.string.podcast_opml) { importExportHelper.onExportPodcastsSelected() }
            .setIcon(R.drawable.ic_rss_feed)
    }

    private fun addMenuItemToSubmenu(
        subMenu: SubMenu,
        @StringRes title: Int,
        onClick: Runnable
    ): MenuItem {
        return setClickListenerToMenuItem(subMenu.add(title), onClick)
    }

    private fun addMenuItemToSubmenu(
        subMenu: SubMenu,
        title: String,
        onClick: Runnable
    ): MenuItem {
        return setClickListenerToMenuItem(subMenu.add(title), onClick)
    }

    private fun setClickListenerToMenuItem(
        menuItem: MenuItem,
        onClick: Runnable
    ): MenuItem {
        menuItem.setOnMenuItemClickListener {
            onClick.run()
            true
        }
        return menuItem
    }

    private fun onImportFromServiceSelected(serviceId: Int) {
        val fragmentManager = fm
        NavigationHelper.openSubscriptionsImportFragment(fragmentManager, serviceId)
    }

    private fun openReorderDialog() {
        FeedGroupReorderDialog().show(parentFragmentManager, null)
    }

    // ////////////////////////////////////////////////////////////////////////
    // Fragment Views
    // ////////////////////////////////////////////////////////////////////////

    override fun initViews(rootView: View, savedInstanceState: Bundle?) {
        super.initViews(rootView, savedInstanceState)
        _binding = FragmentSubscriptionBinding.bind(rootView)
        if (serviceFilterProfileId != activeProfileId) {
            attentionOnly = arguments?.getString(ATTENTION_PROFILE) == activeProfileId
            selectedServiceId = if (attentionOnly) SubscriptionServiceFilter.ALL_SERVICES else SubscriptionServiceFilter.FOLLOW_SELECTED
            serviceFilterProfileId = activeProfileId
        }
        floatingActions = SubscriptionFloatingActions(
            binding,
            createGroup = { if (isResumed && !sortingEnabled) showCreateGroupDialog() },
            search = { actionsHost()?.performConfiguredSearchAction() },
            onSearchVisibilityChanged = { actionsHost()?.notifySubscriptionActionsChanged() }
        )
        sortingEnabled = savedInstanceState?.getString("subscription_sort_profile") == activeProfileId &&
            savedInstanceState?.getBoolean("subscription_sort_enabled") == true

        applySubscriptionLayout()
        binding.itemsList.adapter = groupAdapter
        org.schabi.newpipe.views.JumpToTop.attach(binding.itemsList)
        // Keep the drag surface below the collapsible group header so its
        // right-hand expand button remains tappable even for long subscription lists.
        fastScroller = ListFastScroller.attach(
            binding.itemsList,
            topClearanceDp = 56,
            hideWhileFirstItemVisible = true
        )
        binding.itemsList.itemAnimator = null

        viewModel = ViewModelProvider(this)[SubscriptionViewModel::class.java]
        attentionActions = SubscriptionAttentionActions(this, activeProfileId, subscriptionManager) { running ->
            subscriptionsHeader.retrying = running
            subscriptionsHeader.notifyChanged()
        }
        viewModel.setProfile(activeProfileId)
        viewModel.showAttention(attentionOnly)
        viewModel.setFilterQuery(contextualSearchQuery)
        viewModel.setServiceFilter(selectedServiceId)
        viewModel.stateLiveData.observe(viewLifecycleOwner) { it?.let(this::handleResult) }
        viewModel.feedGroupStateLiveData.observe(viewLifecycleOwner) {
            it?.let { (groups, listViewMode, layout) ->
                handleFeedGroups(groups, listViewMode, layout)
            }
        }

        setupInitialLayout()
        importShortcutKey = getString(R.string.show_subscription_import_shortcut_key)
        actionsStyleKey = getString(R.string.subscription_actions_style_key)
        interfacePreferences = PreferenceManager.getDefaultSharedPreferences(requireContext()).also {
            it.registerOnSharedPreferenceChangeListener(interfacePreferenceListener)
        }
        sortController = SubscriptionSortController(requireContext(), activeProfileId, binding, savedInstanceState) {
            updateUnsubscribeAction()
        }.apply {
            setQuery(contextualSearchQuery)
            setServiceFilter(selectedServiceId)
            setEnabled(sortingEnabled)
            restoreScroll(savedInstanceState)
        }
        updateUnsubscribeAction()
        if (sortingEnabled) updateSortingVisibility()
    }

    private fun showNotificationActions() {
        if (!sortingEnabled || updatingNotifications || view == null) return
        val ids = sortController?.selectedChannels().orEmpty()
            .filter { it.profileId == activeProfileId }.map { it.uid }.toSet()
        if (ids.isEmpty()) return
        val context = requireContext().applicationContext
        val choices = arrayOf(getString(R.string.notification_mode_all_uploads), getString(R.string.notification_mode_disabled))
        notificationDialog?.dismiss()
        notificationDialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.selected_channel_notification_count, ids.size))
            .setItems(choices) { _, index ->
                if (view == null || updatingNotifications || ProfileManager.getActiveProfileId(context) != activeProfileId) return@setItems
                val mode = if (index == 0) NotificationMode.ENABLED else NotificationMode.DISABLED
                updatingNotifications = true
                disposables.add(
                    subscriptionManager.updateSelectedNotificationModes(ids, mode)
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .doFinally { updatingNotifications = false }
                        .subscribe({
                            if (view != null && ProfileManager.getActiveProfileId(context) == activeProfileId) {
                                Toast.makeText(context, choices[index], Toast.LENGTH_SHORT).show()
                            }
                        }, { error ->
                            if (view != null) {
                                ErrorUtil.showSnackbar(this, ErrorInfo(error, UserAction.SUBSCRIPTION_CHANGE, "Selected channel notifications"))
                            }
                        })
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun updateUnsubscribeAction() {
        val hasSelection = sortController?.selectedChannels()?.isNotEmpty() == true
        bulkUnsubscribeMenuItem?.isEnabled = !sortingEnabled || hasSelection
        listOf(addToGroupsMenuItem, removeFromGroupsMenuItem, muteFeedsMenuItem, unmuteFeedsMenuItem, notificationMenuItem).forEach { item ->
            item?.isVisible = sortingEnabled
            item?.isEnabled = sortingEnabled && hasSelection
        }
    }

    private fun toggleSorting() {
        val anchor = if (sortingEnabled) sortController?.scrollAnchor() else browseScrollAnchor()
        sortingEnabled = !sortingEnabled
        sortController?.setEnabled(sortingEnabled)
        updateSortingVisibility()
        if (sortingEnabled) sortController?.scrollTo(anchor) else restoreBrowseScroll(anchor)
        if (sortingEnabled) {
            val list = binding.subscriptionSortList
            list.doOnNextLayout {
                if (_binding?.subscriptionSortList !== list || !sortingEnabled) return@doOnNextLayout
                // Focusing a recycled header or partially visible channel would scroll away
                // from the browsing anchor that was just restored.
                val focusability = list.descendantFocusability
                list.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                list.requestFocus()
                list.descendantFocusability = focusability
            }
        }
        activity.invalidateOptionsMenu()
    }

    private fun browseItemKey(position: Int): String? {
        if (position !in 0 until groupAdapter.itemCount) return null
        return when (val item = groupAdapter.getItem(position)) {
            is ChannelItem -> item.layoutKey
            is org.schabi.newpipe.local.subscription.item.SubscriptionSeparatorItem -> item.entry.key
            else -> null
        }
    }

    private fun browseScrollAnchor(): SubscriptionScrollAnchor? = pendingBrowseAnchor ?: SubscriptionScrollAnchor.capture(binding.itemsList, ::browseItemKey)

    private fun restoreBrowseScroll(anchor: SubscriptionScrollAnchor?) {
        if (anchor == null) return
        val position = (0 until groupAdapter.itemCount).firstOrNull { browseItemKey(it) == anchor.key } ?: return
        // A database emission can arrive before the pending scroll has been laid out.
        // Retain the requested channel rather than recapturing the old visible children.
        pendingBrowseAnchor = anchor
        binding.itemsList.doOnNextLayout {
            if (pendingBrowseAnchor === anchor) pendingBrowseAnchor = null
        }
        (binding.itemsList.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)
            ?.scrollToPositionWithOffset(position, anchor.offset)
    }

    private fun updateSortingVisibility() {
        updateSortingHeader()
        binding.itemsList.animate().cancel()
        binding.itemsList.alpha = 1f
        binding.itemsList.visibility = if (sortingEnabled) View.GONE else View.VISIBLE
        updateFloatingActions()
    }

    private fun updateSortingHeader() {
        if (::subscriptionsHeader.isInitialized && _binding != null) {
            sortController?.controls?.subscriptionSortHeader?.let {
                subscriptionsHeader.bindControls(it, editing = true)
            }
        }
    }

    private fun applySubscriptionLayout() {
        val gridMode = SubscriptionViewModel.shouldUseGridForSubscription(requireContext())
        val fixedColumns = SubscriptionGridColumns.get(requireContext())
        val minimumItemWidth = resources.getDimensionPixelSize(R.dimen.channel_item_grid_min_width)
        binding.itemsList.layoutManager = if (gridMode && fixedColumns > 0) {
            groupAdapter.spanCount = fixedColumns
            GridLayoutManager(requireContext(), fixedColumns).apply {
                spanSizeLookup = groupAdapter.spanSizeLookup
            }
        } else if (gridMode) {
            GridLayoutManagerHelper.create(binding.itemsList, minimumItemWidth) { spanCount ->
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

    private fun setupInitialLayout() {
        Section().apply {
            carouselAdapter = GroupAdapter<GroupieViewHolder<FeedItemCarouselBinding>>()

            carouselAdapter.setOnItemClickListener { item, _ ->
                when (item) {
                    is FeedGroupCardItem ->
                        NavigationHelper.openFeedFragment(fm, item.groupId, item.name)

                    is FeedGroupCardGridItem ->
                        NavigationHelper.openFeedFragment(fm, item.groupId, item.name)

                    is FeedGroupAddNewItem, is FeedGroupAddNewGridItem -> showCreateGroupDialog()

                    is FeedGroupImportItem, is FeedGroupImportGridItem ->
                        importExportHelper.showImportFormats()
                }
            }
            carouselAdapter.setOnItemLongClickListener { item, _ ->
                if ((item is FeedGroupCardItem && isVirtualGroup(item.groupId)) ||
                    (item is FeedGroupCardGridItem && isVirtualGroup(item.groupId))
                ) {
                    return@setOnItemLongClickListener false
                }

                when (item) {
                    is FeedGroupCardItem ->
                        groupActions.show(item.groupId, item.name)

                    is FeedGroupCardGridItem ->
                        groupActions.show(item.groupId, item.name)
                }
                return@setOnItemLongClickListener true
            }

            feedGroupsCarousel = FeedGroupCarouselItem(
                carouselAdapter = carouselAdapter,
                listViewMode = viewModel.getListViewMode(),
                classicMode = !floatingActionsEnabled()
            ).apply { groupLayout = viewModel.getGroupLayout() }

            feedGroupsSortMenuItem = GroupsHeader(
                title = getString(R.string.feed_groups_header_title),
                onSortClicked = ::openReorderDialog,
                onSearchClicked = ::showGroupSearch,
                onToggleListViewModeClicked = ::showGroupLayout,
                onToggleCollapsedClicked = ::toggleGroupsCollapsed,
                listViewMode = viewModel.getListViewMode(),
                collapsed = feedGroupsCollapsed
            ).apply { groupLayout = feedGroupsCarousel.effectiveLayout }

            feedGroupsSection = Section(
                feedGroupsSortMenuItem,
                if (feedGroupsCollapsed) emptyList() else listOf(feedGroupsCarousel)
            )
            add(feedGroupsSection)
            groupAdapter.clear()
            groupAdapter.add(this)
        }

        updateChannelPlaceholder()
        subscriptionsSection.setHideWhenEmpty(true)

        subscriptionsHeader = SubscriptionChannelsHeader(
            onEditClicked = ::toggleSorting,
            onSearchClicked = ::showChannelSearch,
            onToggleCollapsedClicked = { subscriptionsContainer.toggleCollapsed() },
            onFilterClicked = ::showServiceFilter
        ).also { header ->
            header.attentionOnly = attentionOnly
            header.onAttention = {
                attentionOnly = !attentionOnly
                header.attentionOnly = attentionOnly
                attentionTargets = emptyMap()
                subscriptionsContainer.revealChannels()
                updateChannelPlaceholder()
                header.notifyChanged()
                viewModel.showAttention(attentionOnly)
            }
            header.onRetryAll = { attentionActions.retry(attentionTargets.values) }
        }
        subscriptionsContainer = SubscriptionChannelsSection(
            requireContext(),
            activeProfileId,
            subscriptionsHeader,
            subscriptionsSection
        )
        subscriptionsContainer.revealSearchResults(contextualSearchQuery)
        if (attentionOnly || selectedServiceId !in setOf(SubscriptionServiceFilter.ALL_SERVICES, SubscriptionServiceFilter.FOLLOW_SELECTED)) {
            subscriptionsContainer.revealChannels()
        }
        groupAdapter.add(subscriptionsContainer)
        updateServiceFilterHeader()
    }

    override fun setContextualSearchQuery(query: String) {
        val normalized = ContextualSearchHelper.normalizeQuery(query)
        if (contextualSearchQuery != normalized) {
            if (::bulkActions.isInitialized) bulkActions.close()
            if (::groupMembershipActions.isInitialized) groupMembershipActions.close()
        }
        contextualSearchQuery = normalized
        if (::subscriptionsContainer.isInitialized) {
            subscriptionsContainer.revealSearchResults(contextualSearchQuery)
        }
        updateChannelPlaceholder()
        if (::viewModel.isInitialized) {
            viewModel.setFilterQuery(contextualSearchQuery)
        }
        sortController?.setQuery(contextualSearchQuery)
    }

    private fun updateChannelPlaceholder() {
        subscriptionsSection.setPlaceholder(
            if (attentionOnly && !ContextualSearchHelper.isActive(contextualSearchQuery)) {
                SearchNoResultsPlaceholderItem(attention = true)
            } else if (ContextualSearchHelper.isActive(contextualSearchQuery) ||
                selectedServiceId !in setOf(SubscriptionServiceFilter.ALL_SERVICES, SubscriptionServiceFilter.FOLLOW_SELECTED)
            ) {
                SearchNoResultsPlaceholderItem()
            } else {
                ImportSubscriptionsHintPlaceholderItem()
            }
        )
    }

    private fun showServiceFilter() {
        // Retain an explicit provider even after its final subscription is removed.
        val options = SubscriptionServiceFilter.options(requireContext(), availableServiceIds.orEmpty() + selectedServiceId)
        serviceFilterDialog?.dismiss()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.library_service_filter)
            .setSingleChoiceItems(
                options.map { it.label }.toTypedArray(),
                options.indexOfFirst { it.serviceId == selectedServiceId }.coerceAtLeast(0)
            ) { dialog, index ->
                setServiceFilter(options[index].serviceId)
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .create().also { dialog ->
                serviceFilterDialog = dialog
                dialog.setOnDismissListener { if (serviceFilterDialog === dialog) serviceFilterDialog = null }
                dialog.show()
            }
    }

    private fun setServiceFilter(serviceId: Int) {
        if (selectedServiceId == serviceId) return
        bulkActions.close()
        groupMembershipActions.close()
        selectedServiceId = serviceId
        itemsListState = null
        pendingBrowseAnchor = null
        subscriptionsContainer.revealChannels()
        updateChannelPlaceholder()
        updateServiceFilterHeader()
        viewModel.setServiceFilter(serviceId)
        sortController?.setServiceFilter(serviceId)
        activity.invalidateOptionsMenu()
    }

    private fun updateServiceFilterHeader() {
        subscriptionsHeader.serviceFilterName = if (selectedServiceId == SubscriptionServiceFilter.ALL_SERVICES) {
            null
        } else {
            SubscriptionServiceFilter.name(requireContext(), selectedServiceId)
        }
        subscriptionsHeader.notifyChanged()
        updateSortingHeader()
    }

    private fun showGroupSearch() {
        showSearchDialog(R.string.subscription_groups_search) { query ->
            if (feedGroupsCollapsed && query.isNotBlank()) toggleGroupsCollapsed()
            setContextualSearchQuery(query)
        }
    }

    private fun showChannelSearch() {
        showSearchDialog(R.string.subscription_channels_search, ::setContextualSearchQuery)
    }

    private fun showSearchDialog(@StringRes title: Int, onSearch: (String) -> Unit) {
        val input = android.widget.EditText(requireContext()).apply {
            setSingleLine(true)
            hint = getString(title)
            setText(contextualSearchQuery)
            setSelection(text.length)
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setView(input)
            .setPositiveButton(R.string.search) { _, _ ->
                onSearch(input.text?.toString().orEmpty())
            }
            .setNeutralButton(R.string.subscription_groups_clear_search) { _, _ ->
                onSearch("")
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showCreateGroupDialog() {
        FeedGroupDialog.newInstance().show(fm, null)
    }

    private fun actionsHost(): SubscriptionActionsHost? = parentFragment as? SubscriptionActionsHost

    private fun floatingActionsEnabled(): Boolean = actionsHost() != null && SubscriptionFloatingActions.enabled(requireContext())

    override fun onMainNavigationActionsChanged() {
        updateFloatingActions()
    }

    override fun usesFloatingSearchAction(): Boolean = isResumed && floatingActions?.searchIsVisible == true

    private fun updateFloatingActions(active: Boolean = isResumed) {
        val current = floatingActions ?: return
        val host = actionsHost()
        current.update(
            showActions = active && floatingActionsEnabled() && !sortingEnabled && host?.isContextualSearchOpen() != true,
            searchAvailable = host?.isConfiguredSearchAvailable() == true,
            searchLabel = host?.getConfiguredSearchLabel() ?: getString(R.string.search),
            searchIcon = host?.getConfiguredSearchIcon() ?: R.drawable.ic_search
        )
    }

    private fun showGroupLayout() {
        val options = SubscriptionGroupLayout.entries
        val selected = SubscriptionGroupLayout.resolve(viewModel.getGroupLayout(), viewModel.getListViewMode(), !floatingActionsEnabled())
        val currentBinding = binding
        groupLayoutDialog?.dismiss()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.subscription_group_layout_title)
            .setSingleChoiceItems(options.map { getString(it.title) }.toTypedArray(), options.indexOf(selected)) { dialog, index ->
                if (_binding === currentBinding) viewModel.setGroupLayout(options[index])
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .create().also { dialog ->
                groupLayoutDialog = dialog
                dialog.setOnDismissListener { if (groupLayoutDialog === dialog) groupLayoutDialog = null }
                dialog.show()
            }
    }

    private fun toggleGroupsCollapsed() {
        feedGroupsCollapsed = !feedGroupsCollapsed
        PreferenceManager.getDefaultSharedPreferences(requireContext()).edit()
            .putBoolean(SubscriptionGroupsCollapse.key(activeProfileId), feedGroupsCollapsed)
            .apply()
        feedGroupsSortMenuItem.collapsed = feedGroupsCollapsed
        feedGroupsSortMenuItem.notifyChanged(GroupsHeader.PAYLOAD_UPDATE_ICONS)
        feedGroupsSection.update(
            if (feedGroupsCollapsed) emptyList() else listOf(feedGroupsCarousel)
        )
    }

    override fun doInitialLoadLogic() = Unit
    override fun startLoading(forceLoad: Boolean) = Unit

    private val listenerChannelItem = object : OnClickGesture<ChannelInfoItem> {
        override fun selected(selectedItem: ChannelInfoItem) = NavigationHelper.openChannelFragment(
            fm,
            selectedItem.serviceId,
            selectedItem.url,
            selectedItem.name
        )

        override fun held(selectedItem: ChannelInfoItem) = channelActions.show(selectedItem)
    }

    override fun handleResult(result: SubscriptionState) {
        super.handleResult(result)

        when (result) {
            is SubscriptionState.LoadedState -> {
                attentionTargets = result.targets.orEmpty()
                result.serviceIds?.let { serviceIds ->
                    availableServiceIds = serviceIds
                }
                subscriptionsHeader.count = result.subscriptions.count { it is ChannelItem }
                updateServiceFilterHeader()
                val itemVersion = if (SubscriptionViewModel.shouldUseGridForSubscription(requireContext())) {
                    ChannelItem.ItemVersion.GRID
                } else {
                    ChannelItem.ItemVersion.MINI
                }
                result.subscriptions.forEach {
                    if (it is org.schabi.newpipe.local.subscription.item.SubscriptionSeparatorItem) {
                        val entry = it.entry
                        it.onEdit = { sortController?.editSeparator(entry) }
                    }
                    if (it is ChannelItem) {
                        val target = attentionTargets[it.id]
                        it.gesturesListener = if (target == null) {
                            listenerChannelItem
                        } else {
                            object : OnClickGesture<ChannelInfoItem> {
                                override fun selected(selectedItem: ChannelInfoItem) = attentionActions.show(target)
                                override fun held(selectedItem: ChannelInfoItem) = channelActions.show(selectedItem)
                            }
                        }
                        it.itemVersion = itemVersion
                    }
                }

                val anchor = if (sortingEnabled) null else browseScrollAnchor()
                subscriptionsSection.update(result.subscriptions)
                subscriptionsSection.setHideWhenEmpty(false)

                if (itemsListState != null) {
                    binding.itemsList.layoutManager?.onRestoreInstanceState(itemsListState)
                    itemsListState = null
                } else {
                    restoreBrowseScroll(anchor)
                }
            }

            is SubscriptionState.ErrorState -> {
                result.error?.let {
                    showError(ErrorInfo(result.error, UserAction.SOMETHING_ELSE, "Subscriptions"))
                }
            }
        }
    }

    private fun handleFeedGroups(groups: List<Group>, listViewMode: Boolean, layout: SubscriptionGroupLayout?) {
        if (feedGroupsCarouselState != null) {
            feedGroupsCarousel.onRestoreInstanceState(feedGroupsCarouselState)
            feedGroupsCarouselState = null
        }

        val currentBinding = binding
        currentBinding.itemsList.post {
            if (_binding !== currentBinding || context == null) {
                // since this part was posted to the next UI cycle, the fragment might have been
                // removed in the meantime
                return@post
            }

            val savedLayoutState = if (feedGroupsCarousel.groupLayout != layout || feedGroupsCarousel.listViewMode != listViewMode) {
                feedGroupsCarousel.onSaveInstanceState()
            } else {
                null
            }
            feedGroupsCarousel.listViewMode = listViewMode
            feedGroupsCarousel.groupLayout = layout
            feedGroupsSortMenuItem.showSortButton = groups.size > 1
            feedGroupsSortMenuItem.listViewMode = listViewMode

            // update items here to prevent flickering
            carouselAdapter.apply {
                clear()
                if (listViewMode) {
                    add(FeedGroupCardItem(GROUP_ALL_ID, getString(R.string.all), FeedGroupIcon.WHATS_NEW))
                } else {
                    add(FeedGroupCardGridItem(GROUP_ALL_ID, getString(R.string.all), FeedGroupIcon.WHATS_NEW))
                }
                addAll(groups)
                if (listViewMode) {
                    add(FeedGroupCardItem(GROUP_UNGROUPED_ID, getString(R.string.feed_group_ungrouped), FeedGroupIcon.ALL))
                } else {
                    add(FeedGroupCardGridItem(GROUP_UNGROUPED_ID, getString(R.string.feed_group_ungrouped), FeedGroupIcon.ALL))
                }
            }
            updateGroupShortcuts()
            if (savedLayoutState != null) feedGroupsCarousel.onRestoreInstanceState(savedLayoutState)
            feedGroupsCarousel.notifyChanged(FeedGroupCarouselItem.PAYLOAD_UPDATE_LIST_VIEW_MODE)
        }
    }

    private fun showImportShortcut(): Boolean = PreferenceManager.getDefaultSharedPreferences(requireContext())
        .getBoolean(getString(R.string.show_subscription_import_shortcut_key), true)

    private fun updateGroupShortcuts() {
        if (!::carouselAdapter.isInitialized) return
        val classicMode = !floatingActionsEnabled()
        if (feedGroupsCarousel.classicMode != classicMode) {
            feedGroupsCarousel.classicMode = classicMode
            feedGroupsCarousel.notifyChanged(FeedGroupCarouselItem.PAYLOAD_UPDATE_ACTIONS_STYLE)
        }
        feedGroupsSortMenuItem.groupLayout = feedGroupsCarousel.effectiveLayout
        feedGroupsSortMenuItem.notifyChanged(GroupsHeader.PAYLOAD_UPDATE_ICONS)
        if (carouselAdapter.itemCount == 0) return
        SubscriptionGroupShortcuts.update(
            carouselAdapter,
            listMode = feedGroupsCarousel.listViewMode,
            showCreate = classicMode,
            showImport = showImportShortcut()
        )
    }

    // /////////////////////////////////////////////////////////////////////////
    // Contract
    // /////////////////////////////////////////////////////////////////////////

    override fun showLoading() {
        super.showLoading()
        binding.itemsList.animate(false, 100)
    }

    override fun hideLoading() {
        super.hideLoading()
        if (sortingEnabled) updateSortingVisibility() else binding.itemsList.animate(true, 200)
    }

    companion object {
        private const val ATTENTION_PROFILE = "attention_profile"

        @JvmStatic
        fun forAttention(profileId: String) = SubscriptionFragment().apply {
            arguments = Bundle().apply { putString(ATTENTION_PROFILE, profileId) }
        }

        val JSON_MIME_TYPE = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension("json") ?: "application/octet-stream"
    }
}
