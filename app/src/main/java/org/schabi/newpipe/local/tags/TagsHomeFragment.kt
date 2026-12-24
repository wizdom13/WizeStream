/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Bundle
import android.text.InputFilter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCapabilities
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry
import org.schabi.newpipe.extractor.plugin.TagCombination
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagFilterGroup
import org.schabi.newpipe.extractor.plugin.TagFilterKind
import org.schabi.newpipe.extractor.plugin.TagFilterOption
import org.schabi.newpipe.extractor.plugin.TagOptionsRequest
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ContentBlockingHelper
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.ThemeHelper

/** Provider discovery and the profile's local tags have independent sources. */
class TagsHomeFragment : Fragment() {
    private data class Ui(
        val root: LinearLayout,
        val service: TextView,
        val follow: MaterialButton,
        val favorite: MaterialButton,
        val related: MaterialButton,
        val refresh: MaterialButton,
        val filter: MaterialButton,
        val sort: MaterialButton,
        val selectedPanel: LinearLayout,
        val selected: ChipGroup,
        val favoritesPanel: LinearLayout,
        val favorites: ChipGroup,
        val title: TextView,
        val status: TextView,
        val search: MaterialButton,
        val collected: MaterialButton,
        val catalog: ChipGroup,
        val scroll: ScrollView,
        val previous: MaterialButton,
        val next: MaterialButton
    )

    private var ui: Ui? = null
    private var collectedTags: CollectedTagsPanel? = null
    private var collectedVisible = false
    private var providerMode = false
    private var presentationScope: TagScope? = null
    private val backNavigation = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (collectedVisible) collectedTags?.goBack() else showCollected()
        }
    }
    private var prefs: SharedPreferences? = null
    private var started = false
    private var scope: TagScope? = null
    private var browser: NativePluginTagBrowser? = null
    private var capabilities: TagCapabilities? = null
    private var request: TagBrowseRequest? = null
    private val pages = ProviderTagPages()
    private var scrollPosition = 0
    private var statusMessage: Int? = null
    private var dialog: AlertDialog? = null
    private var busy = false
    private var relatedMode = false
    private var query = ""
    private var order = ProviderTagOrder.PROVIDER
    private val filters = linkedMapOf<String, List<String>>()
    private val selection = ProviderTagSelection()
    private var favorites = emptyList<TagCatalogEntry>()
    private val entries get() = pages.entries
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        val context = context
        if (context != null) {
            if (key != null && ThemeHelper.isListLayoutPreference(context, key)) {
                ui?.root?.post { if (started) collectedTags?.refreshVideoLayout() }
            }
            val sizeChanged = key == context.getString(R.string.collected_tags_page_size_key)
            if (sizeChanged && collectedVisible || key == IncognitoMode.KEY ||
                key == ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY ||
                key == context.getString(R.string.current_service_key) ||
                key == context.getString(R.string.plugins_show_nsfw_key) ||
                key == context.getString(R.string.show_age_restricted_content) ||
                ContentBlockingHelper.isPreferenceKey(context, key)
            ) {
                ui?.root?.post { if (started) reset() }
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val context = inflater.context
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        fun label(text: Int? = null) = TextView(context).apply {
            if (text != null) setText(text)
        }
        fun button(text: Int, action: () -> Unit) = MaterialButton(context).apply {
            setText(text)
            isAllCaps = false
            setOnClickListener { action() }
        }
        fun group() = ChipGroup(context).apply {
            isSingleLine = false
            chipSpacingHorizontal = dp(6)
            chipSpacingVertical = dp(4)
        }
        fun panel(title: Int, chips: ChipGroup) = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(title))
            addView(chips, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val service = label().also { root.addView(it) }
        val follow = button(R.string.tags_provider_follow) { chooseCombination(false) }
        val favorite = button(R.string.tags_provider_favorites, ::saveFavorites)
        val related = button(R.string.tags_provider_related) { chooseCombination(true) }
        val refresh = button(R.string.tags_provider_refresh, ::refresh)
        root.addView(tagActionRow(dp(4), dp(4), follow, favorite, related, refresh))
        val filter = button(R.string.tags_provider_filter, ::showFilters)
        val sort = button(R.string.tags_provider_sort, ::showSort)
        root.addView(tagActionRow(dp(4), dp(8), filter, sort))

        val selected = group()
        val selectedPanel = panel(R.string.tags_provider_selected, selected)
        val favoriteChips = group()
        val favoritesPanel = panel(R.string.tags_favorites, favoriteChips)
        val title = label(R.string.tags_provider_general)
        val status = label().apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val search = button(R.string.tags_provider_search, ::searchTags).apply { visibility = View.GONE }
        val collected = button(R.string.tags_collected_title, ::showCollected).apply { visibility = View.GONE }
        val catalog = group()
        val previous = button(R.string.tags_provider_previous) { navigatePage(false) }
        val next = button(R.string.tags_provider_next) { navigatePage(true) }
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(selectedPanel)
                    addView(favoritesPanel)
                    addView(title)
                    addView(status)
                    addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    addView(collected, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    addView(catalog, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    addView(tagActionRow(dp(4), dp(8), previous, next))
                }
            )
        }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        ui = Ui(root, service, follow, favorite, related, refresh, filter, sort, selectedPanel, selected, favoritesPanel, favoriteChips, title, status, search, collected, catalog, scroll, previous, next)
        return FrameLayout(context).apply { addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val panel = CollectedTagsPanel(
            view.context,
            viewLifecycleOwner.lifecycleScope,
            ::openProvider,
            { owner, item ->
                NavigationHelper.openVideoDetailFragment(
                    requireContext(),
                    requireActivity().supportFragmentManager,
                    owner.serviceId,
                    item.contentUrl,
                    item.title,
                    null,
                    false
                )
            },
            ::updateBackNavigation
        )
        collectedTags = panel
        (view as FrameLayout).addView(panel.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backNavigation)
    }

    private fun updateBackNavigation() {
        backNavigation.isEnabled = isResumed && if (collectedVisible) {
            collectedTags?.canGoBack == true
        } else {
            providerMode && scope != null
        }
    }

    private fun openProvider() {
        val owner = scope ?: return
        if (!NativePluginTagBrowser.available(owner)) {
            searchTags()
            return
        }
        providerMode = true
        val lookup = BuiltInTagProviders.isLookupOnly(owner.serviceId)
        reset(loadProviderCatalog = !lookup)
        if (lookup) searchTags()
    }

    private fun showCollected() {
        providerMode = false
        reset()
    }

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value + 0.5f).toInt()

    override fun onStart() {
        super.onStart()
        started = true
        prefs = PreferenceManager.getDefaultSharedPreferences(requireContext()).also {
            it.registerOnSharedPreferenceChangeListener(listener)
        }
        val owner = scope
        if (collectedVisible && owner != null && owner.isCurrent(requireContext()) &&
            owner.serviceId == ServiceHelper.getSelectedServiceId(requireContext())
        ) {
            collectedTags?.start(owner)
        } else if (owner == null || !current()) {
            reset()
        } else {
            val context = requireContext()
            favorites = TagSavedStore.providerFavorites(context, owner)
            ui?.service?.text = getString(R.string.tags_home_service, ServiceHelper.getSelectedServiceName(context))
            statusMessage?.let(::message)
            render()
            val active = browser
            ui?.scroll?.let { view ->
                view.post {
                    if (ui?.scroll === view && active != null && owns(active)) view.scrollTo(0, scrollPosition)
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        collectedTags?.refreshVideoLayout()
    }

    override fun onResume() {
        super.onResume()
        if (parentFragment == null) ThemeHelper.setTitleToAppCompatActivity(activity, getString(R.string.tags_home_title))
        if (started && (browser?.current() == false || scope?.isCurrent(requireContext()) == false)) reset()
        updateBackNavigation()
    }

    override fun onPause() {
        backNavigation.isEnabled = false
        super.onPause()
    }

    override fun onStop() {
        started = false
        prefs?.unregisterOnSharedPreferenceChangeListener(listener)
        prefs = null
        dialog?.dismiss()
        dialog = null
        scrollPosition = ui?.scroll?.scrollY ?: 0
        if (collectedVisible) {
            collectedTags?.pause()
        } else if (busy || browser?.current() != true) {
            retire()
        }
        super.onStop()
    }

    override fun onDestroyView() {
        collectedTags?.clear()
        collectedTags = null
        collectedVisible = false
        backNavigation.isEnabled = false
        ui = null
        super.onDestroyView()
    }

    override fun onDestroy() {
        retire()
        super.onDestroy()
    }

    private fun retire() {
        collectedTags?.clear()
        collectedVisible = false
        ui?.root?.visibility = View.VISIBLE
        ui?.collected?.visibility = View.GONE
        browser?.close()
        browser = null
        dialog?.dismiss()
        dialog = null
        scope = null
        capabilities = null
        request = null
        scrollPosition = 0
        statusMessage = null
        busy = false
        relatedMode = false
        query = ""
        filters.clear()
        order = ProviderTagOrder.PROVIDER
        selection.clear()
        favorites = emptyList()
        pages.restart(false)
        render()
        updateBackNavigation()
    }

    private fun reset(loadProviderCatalog: Boolean = true) {
        retire()
        val context = context ?: return
        ui?.service?.text = getString(R.string.tags_home_service, ServiceHelper.getSelectedServiceName(context))
        if (!started || IncognitoMode.isEnabled(context) || KidsMode.isEnabled(context)) {
            message(R.string.tags_provider_private_unavailable)
            return
        }
        if (!TagAccessPolicy.permits(context)) {
            message(R.string.tags_provider_blocking_unavailable)
            return
        }
        val owner = TagScope.capture(context, ServiceHelper.getSelectedServiceId(context))
        if (owner != null && !owner.providerAllowed(context)) {
            message(R.string.tags_provider_age_unavailable)
            return
        }
        if (owner == null || !owner.isCurrent(context)) {
            message(R.string.tags_service_unavailable)
            return
        }
        if (presentationScope != owner) providerMode = false
        presentationScope = owner
        scope = owner
        if (!providerMode) {
            collectedVisible = true
            ui?.root?.visibility = View.GONE
            collectedTags?.start(owner)
            return
        }
        ui?.collected?.visibility = View.VISIBLE
        updateBackNavigation()
        favorites = TagSavedStore.providerFavorites(context, owner)
        browser = NativePluginTagBrowser.create(this, owner)
        if (browser == null) {
            val reason = when (owner.serviceId) {
                org.schabi.newpipe.extractor.ServiceList.Vimeo.serviceId -> R.string.tags_provider_vimeo_token
                org.schabi.newpipe.extractor.ServiceList.Rumble.serviceId -> R.string.tags_provider_rumble_unavailable
                org.schabi.newpipe.extractor.ServiceList.Podcasts.serviceId -> R.string.tags_provider_podcasts_unavailable
                else -> R.string.tags_provider_unavailable
            }
            message(reason)
            render()
            return
        }
        if (loadProviderCatalog) {
            reloadCatalog()
        } else {
            message(R.string.tags_provider_lookup_prompt)
            render()
        }
    }

    private fun current(): Boolean = started && browser?.current() == true

    private fun message(text: Int) {
        statusMessage = text
        ui?.status?.setText(text)
    }

    private fun refresh() {
        if (!current()) reset() else reloadCatalog(keepVisible = !relatedMode)
    }

    private fun navigatePage(forward: Boolean) {
        if (!current() || busy || relatedMode) return
        if (pages.move(forward)) {
            render()
            ui?.scroll?.scrollTo(0, 0)
        } else if (forward) {
            pages.nextCursor?.let(::loadCatalog)
        }
    }

    private fun reloadCatalog(keepVisible: Boolean = false) {
        val active = browser ?: return
        if (!current() || busy) return
        relatedMode = false
        pages.restart(keepVisible)
        request = TagBrowseRequest(active.queryContext, query, filters)
        render()
        loadCatalog(null)
    }

    private fun loadCatalog(cursor: String?) {
        val active = browser ?: return
        val browse = request ?: return
        if (!current() || busy || relatedMode) return
        beginLoad()
        if (!active.catalog(browse, cursor, { result ->
                if (!owns(active)) return@catalog
                capabilities = result.capabilities
                pages.accept(result.page?.entries.orEmpty(), result.page?.nextCursor, first = cursor == null)
                message(
                    when {
                        result.page == null -> R.string.tags_provider_unavailable
                        BuiltInTagProviders.isLookupOnly(scope?.serviceId) && browse.query.isBlank() -> R.string.tags_provider_lookup_prompt
                        entries.isEmpty() -> R.string.tags_provider_empty
                        scope?.serviceId == org.schabi.newpipe.extractor.ServiceList.Odysee.serviceId -> R.string.tags_provider_published_snapshot
                        scope?.serviceId == org.schabi.newpipe.extractor.ServiceList.NicoNico.serviceId -> R.string.tags_provider_niconico_trends
                        scope?.serviceId == org.schabi.newpipe.extractor.ServiceList.BitChute.serviceId -> R.string.tags_provider_bitchute_trends
                        scope?.serviceId == org.schabi.newpipe.extractor.ServiceList.SoundCloud.serviceId -> R.string.tags_provider_soundcloud_genres
                        scope?.serviceId == org.schabi.newpipe.extractor.ServiceList.BiliBili.serviceId -> R.string.tags_provider_bilibili_lookup
                        BuiltInTagProviders.isLookupOnly(scope?.serviceId) -> R.string.tags_provider_lookup_source
                        else -> R.string.tags_provider_source
                    }
                )
                finishLoad()
                ui?.scroll?.scrollTo(0, 0)
            }, { failed(active) })
        ) {
            failed(active)
        }
    }

    private fun owns(active: NativePluginTagBrowser): Boolean = browser === active && current()

    private fun beginLoad() {
        busy = true
        message(R.string.tags_loading)
        controls()
    }

    private fun finishLoad() {
        busy = false
        render()
    }

    private fun failed(active: NativePluginTagBrowser) {
        if (browser !== active || !started) return
        if (!current()) {
            reset()
            return
        }
        message(R.string.tags_load_failed)
        finishLoad()
    }

    private fun render() {
        val view = ui ?: return
        val available = current() && !busy
        fun chips(group: ChipGroup, tags: List<TagCatalogEntry>, favorite: Boolean) {
            renderProviderTagChips(group, tags, favorite, available, selection::contains, ::toggle, ::removeFavorite)
        }
        view.selectedPanel.visibility = if (selection.entries.isEmpty()) View.GONE else View.VISIBLE
        chips(view.selected, selection.entries, false)
        view.favoritesPanel.visibility = if (favorites.isEmpty()) View.GONE else View.VISIBLE
        chips(view.favorites, ProviderTagOrder.AZ.arrange(favorites), true)
        chips(view.catalog, order.arrange(unfavoritedProviderTags(entries, favorites)), false)
        val mode = searchMode()
        view.title.visibility = if (mode == TagSearchMode.SERVICE || mode == TagSearchMode.EXACT && entries.isEmpty()) View.GONE else View.VISIBLE
        view.title.setText(
            when {
                relatedMode -> R.string.tags_provider_related_title
                mode == TagSearchMode.EXACT -> R.string.tags_provider_lookup_source
                else -> R.string.tags_provider_general
            }
        )
        controls(mode)
    }

    private fun controls(mode: TagSearchMode = searchMode()) {
        val view = ui ?: return
        val available = current() && !busy
        val selected = selection.entries.isNotEmpty()
        view.search.visibility = if (mode == TagSearchMode.NONE) View.GONE else View.VISIBLE
        view.search.isEnabled = !busy && mode != TagSearchMode.NONE
        view.search.setText(if (mode == TagSearchMode.SERVICE) R.string.tags_search_service else R.string.tags_provider_search)
        view.follow.isEnabled = available && selected && capabilities?.supportsTagContent == true
        view.related.isEnabled = available && selected && capabilities?.supportsRelatedTags == true
        view.favorite.isEnabled = available && selected
        view.refresh.isEnabled = started && !busy
        view.filter.isEnabled = available && capabilities?.supportsCatalog == true
        view.sort.isEnabled = available && capabilities?.supportsCatalog == true
        view.previous.visibility = if (!relatedMode && pages.hasPrevious) View.VISIBLE else View.GONE
        view.previous.isEnabled = available
        view.next.visibility = if (!relatedMode && (pages.hasForward || pages.nextCursor != null)) View.VISIBLE else View.GONE
        view.next.isEnabled = available
        listOf(view.selected, view.favorites, view.catalog).forEach { group ->
            for (index in 0 until group.childCount) group.getChildAt(index).isEnabled = available
        }
    }

    private fun toggle(tag: TagCatalogEntry) {
        if (!current() || busy) return
        if (!selection.toggle(tag)) message(R.string.tags_provider_selection_limit)
        render()
    }

    private fun saveFavorites() {
        val owner = scope ?: return
        if (!current() || busy || selection.entries.isEmpty()) return
        val context = requireContext()
        if (TagSavedStore.addProviderFavorites(context, owner, selection.entries)) {
            favorites = TagSavedStore.providerFavorites(context, owner)
            message(R.string.tags_saved_updated)
        } else {
            message(R.string.tags_provider_favorites_limit)
        }
        render()
    }

    private fun removeFavorite(tag: TagCatalogEntry) {
        val owner = scope ?: return
        if (!current() || busy) return
        val active = browser ?: return
        dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.tags_provider_remove_favorite)
            .setMessage(tag.label)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                if (owns(active) && TagSavedStore.removeProviderFavorite(requireContext(), owner, tag.id)) {
                    favorites = TagSavedStore.providerFavorites(requireContext(), owner)
                    render()
                }
            }
            .show()
    }

    private fun chooseCombination(related: Boolean) {
        val active = browser ?: return
        val supported = capabilities ?: return
        val tags = selection.entries
        if (!current() || busy || tags.isEmpty() || !supported.supportsTagContent) return
        if (BuiltInTagProviders.isLookupOnly(scope?.serviceId) && tags.size != 1) {
            message(R.string.tags_provider_lookup_single)
            return
        }
        if (related && !supported.supportsRelatedTags) {
            message(R.string.tags_provider_related_unavailable)
            return
        }
        fun browse(combination: TagCombination) {
            if (!owns(active)) return
            val content = TagContentRequest(active.queryContext, tags.map { it.id }, combination, emptyList(), emptyMap())
            loadContent(content, null, related)
        }
        val choices = listOf(TagCombination.ALL, TagCombination.ANY).filter { it in supported.combinations }
        if (choices.size == 2 && tags.size > 1) {
            dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.tags_provider_selected)
                .setItems(arrayOf(getString(R.string.tags_match_all), getString(R.string.tags_match_any))) { _, index -> browse(choices[index]) }
                .setNegativeButton(R.string.cancel, null)
                .show()
        } else {
            choices.firstOrNull()?.let(::browse)
        }
    }

    private fun loadContent(content: TagContentRequest, cursor: String?, related: Boolean) {
        val active = browser ?: return
        if (!current() || busy) return
        beginLoad()
        if (!active.content(content, cursor, { result ->
                if (!owns(active)) return@content
                if (related) {
                    relatedMode = true
                    pages.accept(result.related, null, first = true)
                    message(if (entries.isEmpty()) R.string.tags_provider_empty else R.string.tags_provider_source)
                    finishLoad()
                    ui?.scroll?.scrollTo(0, 0)
                } else {
                    val source = if (scope?.serviceId == org.schabi.newpipe.extractor.ServiceList.YouTube.serviceId) {
                        R.string.tags_provider_youtube_content
                    } else {
                        R.string.tags_provider_source
                    }
                    message(source)
                    finishLoad()
                    showContent(active, content, result)
                }
            }, { failed(active) })
        ) {
            failed(active)
        }
    }

    private fun showContent(active: NativePluginTagBrowser, content: TagContentRequest, result: NativePluginTagBrowser.ContentResult) {
        val builder = MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (scope?.serviceId == org.schabi.newpipe.extractor.ServiceList.YouTube.serviceId) R.string.tags_provider_youtube_content else R.string.tags_provider_follow)
            .setNegativeButton(R.string.cancel, null)
        if (result.rows.isEmpty()) {
            builder.setMessage(R.string.tags_provider_empty)
        } else {
            builder.setItems(result.rows.map { it.title }.toTypedArray()) { _, index ->
                if (owns(active)) active.navigate(result.rows[index])
            }
        }
        result.next?.let { next ->
            builder.setNeutralButton(R.string.tags_provider_next) { _, _ -> if (owns(active)) loadContent(content, next, false) }
        }
        dialog = builder.show()
    }

    private fun searchMode(): TagSearchMode {
        val owner = scope ?: return TagSearchMode.NONE
        val context = context ?: return TagSearchMode.NONE
        if (!started || !owner.isCurrent(context) || ServiceHelper.getSelectedServiceId(context) != owner.serviceId) {
            return TagSearchMode.NONE
        }
        val active = browser
        if (active != null && !active.current()) return TagSearchMode.NONE
        if (statusMessage == R.string.tags_load_failed && entries.isEmpty() && !BuiltInTagProviders.isLookupOnly(owner.serviceId)) {
            return TagSearchMode.SERVICE
        }
        return tagSearchMode(active != null, capabilities?.supportsCatalog, BuiltInTagProviders.isLookupOnly(owner.serviceId))
    }

    private fun searchTags() {
        if (busy) return
        when (searchMode()) {
            TagSearchMode.EXACT -> editQuery(R.string.tags_provider_search, query) {
                query = it
                reloadCatalog()
            }

            TagSearchMode.SERVICE -> {
                val owner = scope ?: return
                val ticket = IncognitoMode.capturePublicSession(requireContext())
                if (ticket < 0) return
                showQueryDialog(R.string.tags_search_service, "") { value ->
                    val context = context ?: return@showQueryDialog
                    if (scope === owner && searchMode() == TagSearchMode.SERVICE &&
                        IncognitoMode.isPublicSessionCurrent(context, ticket)
                    ) {
                        TagText.label(value)?.let { NavigationHelper.openSearch(context, owner.serviceId, it) }
                    }
                }
            }

            TagSearchMode.NONE -> Unit
        }
    }

    private fun showFilters() {
        val active = browser ?: return
        if (!current() || busy) return
        val groups = capabilities?.catalogFilters.orEmpty().filter { it.kind != TagFilterKind.SORT }
        val labels = listOf(getString(R.string.tags_provider_search)) + groups.map { it.label } + getString(R.string.tags_reset_filters)
        dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.tags_provider_filter)
            .setItems(labels.toTypedArray()) { _, index ->
                if (owns(active)) {
                    when (index) {
                        0 -> editQuery(R.string.tags_provider_search, query) {
                            query = it
                            reloadCatalog()
                        }

                        labels.lastIndex -> {
                            query = ""
                            groups.forEach { filters.remove(it.id) }
                            reloadCatalog()
                        }

                        else -> showGroup(groups[index - 1])
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showSort() {
        val active = browser ?: return
        if (!current() || busy) return
        val sortGroups = capabilities?.catalogFilters.orEmpty().filter { it.kind == TagFilterKind.SORT }
        val labels = listOf(
            R.string.tags_provider_default_order,
            R.string.tags_provider_sort_az,
            R.string.tags_provider_sort_za,
            R.string.tags_provider_sort_count
        ).map(::getString) + sortGroups.map { it.label }
        dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.tags_provider_sort)
            .setItems(labels.toTypedArray()) { _, index ->
                if (owns(active)) {
                    if (index < ProviderTagOrder.entries.size) {
                        order = ProviderTagOrder.entries[index]
                        val changed = sortGroups.map { filters.remove(it.id) }.any { it != null }
                        if (changed) reloadCatalog() else render()
                    } else {
                        showGroup(sortGroups[index - ProviderTagOrder.entries.size])
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showGroup(group: TagFilterGroup) {
        if (group.searchable) {
            editQuery(R.string.tags_provider_search, "") { query ->
                val browse = request ?: return@editQuery
                loadOptions(group, TagOptionsRequest(browse, null, group.id, query), null)
            }
        } else {
            selectOptions(group, group.options)
        }
    }

    private fun loadOptions(
        group: TagFilterGroup,
        options: TagOptionsRequest,
        cursor: String?,
        staged: Set<String> = filters[group.id].orEmpty().toSet()
    ) {
        val active = browser ?: return
        if (!current() || busy) return
        beginLoad()
        if (!active.options(options, cursor, { page ->
                if (!owns(active)) return@options
                message(R.string.tags_provider_source)
                finishLoad()
                selectOptions(
                    group,
                    page.options,
                    staged,
                    page.nextCursor?.let { next -> { values -> loadOptions(group, options, next, values) } }
                )
            }, { failed(active) })
        ) {
            failed(active)
        }
    }

    private fun selectOptions(
        group: TagFilterGroup,
        options: List<TagFilterOption>,
        staged: Set<String> = filters[group.id].orEmpty().toSet(),
        next: ((Set<String>) -> Unit)? = null
    ) {
        val active = browser ?: return
        val selected = staged.toMutableSet()
        val labels = options.map { it.label }.toTypedArray()
        val checked = BooleanArray(options.size) { options[it].id in selected }
        val builder = MaterialAlertDialogBuilder(requireContext())
            .setTitle(group.label)
            .setMultiChoiceItems(labels, checked) { picker, index, value ->
                val id = options[index].id
                if (!value) {
                    selected.remove(id)
                } else if (selected.size < group.maxSelections) {
                    selected.add(id)
                } else {
                    (picker as AlertDialog).listView.setItemChecked(index, false)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                if (owns(active)) applyGroup(group, selected.toList())
            }
        if (next != null) {
            builder.setNeutralButton(R.string.tags_provider_next) { _, _ -> if (owns(active)) next(selected.toSet()) }
        } else {
            builder.setNeutralButton(R.string.tags_provider_default_filter) { _, _ -> if (owns(active)) applyGroup(group, emptyList()) }
        }
        dialog = builder.show()
    }

    private fun applyGroup(group: TagFilterGroup, values: List<String>) {
        if (values.isEmpty()) filters.remove(group.id) else filters[group.id] = values
        if (group.kind == TagFilterKind.SORT) order = ProviderTagOrder.PROVIDER
        reloadCatalog()
    }

    private fun editQuery(title: Int, initial: String, action: (String) -> Unit) {
        val active = browser ?: return
        showQueryDialog(title, initial) { if (owns(active)) action(it) }
    }

    private fun showQueryDialog(title: Int, initial: String, action: (String) -> Unit) {
        val input = EditText(requireContext()).apply {
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(128))
            setText(initial)
        }
        dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setView(input)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                val value = input.text.toString().trim()
                if (value.none(Char::isISOControl)) action(value)
            }
            .show()
    }
}

internal enum class TagSearchMode { NONE, EXACT, SERVICE }

internal fun tagSearchMode(hasBrowser: Boolean, catalog: Boolean?, lookupOnly: Boolean): TagSearchMode = when {
    !hasBrowser || catalog == false -> TagSearchMode.SERVICE
    lookupOnly -> TagSearchMode.EXACT
    else -> TagSearchMode.NONE
}

internal fun tagActionRow(gap: Int, padding: Int, vararg buttons: MaterialButton): LinearLayout {
    return LinearLayout(buttons.first().context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        buttons.forEachIndexed { index, button ->
            button.minWidth = 0
            button.minimumWidth = 0
            button.setPaddingRelative(padding, button.paddingTop, padding, button.paddingBottom)
            addView(
                button,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index > 0) marginStart = gap
                }
            )
        }
    }
}
