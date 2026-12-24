/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.content.Context
import android.text.InputFilter
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.info_list.InfoListAdapter
import org.schabi.newpipe.info_list.ItemViewMode
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.util.ContentBlockingHelper
import org.schabi.newpipe.util.GridLayoutManagerHelper
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.ThemeHelper
import org.schabi.newpipe.views.SuperScrollLayoutManager

internal class CollectedTagsPanel(
    private val context: Context,
    private val lifecycle: CoroutineScope,
    private val openProvider: () -> Unit,
    private val openVideo: (TagScope, TagContentRow) -> Unit,
    private val navigationChanged: () -> Unit
) {
    private class Level(val tag: CollectedTag?, pageSize: Int, val spec: TagBrowseSpec, val only: Boolean) {
        var favorites = emptyMap<String, String>()
        var pages = TagPageWindow(spec.sort, pageSize)
        var position = 0
        var offset = 0
    }

    private val appContext = context.applicationContext
    private val levels = ArrayList<Level>()
    private val selected = linkedSetOf<String>()
    private val adapter = CollectedTagChips(
        context,
        { levels.lastOrNull()?.pages?.item(it) },
        { levels.lastOrNull()?.pages?.size ?: 0 },
        selected,
        { levels.lastOrNull()?.favorites?.containsKey(it) == true },
        ::toggle,
        ::tagMenu
    )
    private val grid = adapter.grid
    private var owner: TagScope? = null
    private var ticket = -1L
    private var active = false
    private var generation = 0L
    private var pageSize = TagObservationDao.PAGE_SIZE
    private var pageJob: Job? = null
    private var actionJob: Job? = null
    private var dialog: AlertDialog? = null
    private var failed = false
    private val service = TextView(context)
    private val title = TextView(context)
    private val status = TextView(context).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private val collection = button(R.string.tags_collection_manage, ::manageCollection)
    private val provider = button(R.string.tags_provider_search) { if (current()) openProvider() }
    private val search = button(R.string.tags_search_service) {
        val scope = owner ?: return@button
        if (current(scope)) NavigationHelper.openSearch(context, scope.serviceId, selected.joinToString(" "))
    }.apply { isVisible = false }
    private val saveFilter = button(R.string.tags_add_favorite) {
        val query = levels.last().spec.query
        val key = TagText.key(query) ?: return@button
        edit(CollectedTag(key, query, 0, 0, 0), pinned = false, remove = false)
    }.apply { isVisible = false }
    private val back = button(R.string.back) { goBack() }
    private val matches = button(R.string.tags_local_matches, ::showMatches)
    private val navigation = tagActionRow(dp(4), dp(8), back, matches)
    private val favorites = button(R.string.tags_provider_favorites) {
        val level = levels.last()
        selected.clear()
        reload(level.spec, !level.only)
    }.apply {
        isCheckable = true
        setIconResource(R.drawable.ic_material_switch_check)
        iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
    }
    private val filters = tagActionRow(dp(4), dp(4), button(R.string.tags_provider_filter, ::filter), button(R.string.tags_provider_sort, ::sort), favorites)
    private val management = tagActionRow(dp(4), dp(8), collection, button(R.string.tags_provider_refresh, ::refresh))
    private var showingMatches = false
    private var afterVideo: String? = null
    private var videosDone = false
    private val rows = mutableMapOf<String, TagContentRow>()
    private fun videoAdapter() = InfoListAdapter(context, ContentBlockingHelper.Target.SEARCH).apply {
        setOnStreamSelectedListener { item ->
            val scope = owner
            val row = rows[item.url]
            if (showingMatches && scope != null && row != null && current(scope) && scope.safePage(row.contentUrl, row.contentKey)) {
                openVideo(scope, row)
            }
        }
    }
    private val results = RecyclerView(context).apply {
        isVisible = false
        addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = requestVideos()
        })
    }
    private val list = RecyclerView(context).apply {
        layoutManager = grid
        adapter = this@CollectedTagsPanel.adapter
        addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = requestVisible()
        })
    }

    // Reserve space for the list in landscape and split screen. Keep navigation outside the scroll area.
    private val header = object : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val bounded = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                heightMeasureSpec
            } else {
                val space = MeasureSpec.getSize(heightMeasureSpec)
                val limit = if (space < dp(320)) space * 2 / 5 else space / 2
                MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST)
            }
            super.onMeasure(widthMeasureSpec, bounded)
        }
    }

    private val controls = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(service)
        addView(management)
        addView(provider)
        addView(filters)
        addView(title)
        addView(status)
        addView(saveFilter)
        addView(search)
    }

    val view = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(8), dp(12), dp(8))
        header.addView(controls, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        addView(header, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        addView(navigation)
        addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(results, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        visibility = View.GONE
    }

    val canGoBack: Boolean get() = active && (showingMatches || levels.size > 1)

    fun start(scope: TagScope) {
        if (scope.serviceId != ServiceHelper.getSelectedServiceId(context)) {
            clear()
            return
        }
        val nextSize = CollectedTagPaging.read(context)
        if (owner != scope || !IncognitoMode.isPublicSessionCurrent(context, ticket) || nextSize != pageSize) {
            clear()
            owner = scope
            ticket = IncognitoMode.capturePublicSession(context)
            pageSize = nextSize
            levels.add(Level(null, pageSize, TagBrowseSpec(), false))
        }
        active = true
        service.text = context.getString(R.string.tags_home_service, ServiceHelper.getSelectedServiceName(context))
        provider.setText(
            when {
                !NativePluginTagBrowser.available(scope) -> R.string.tags_search_service
                BuiltInTagProviders.isLookupOnly(scope.serviceId) -> R.string.tags_provider_search
                else -> R.string.tags_browse_provider
            }
        )
        view.isVisible = true
        if (showingMatches) {
            refreshVideoLayout()
            requestVideos()
        } else {
            showLevel()
        }
    }

    fun pause() {
        if (active && !showingMatches) savePosition()
        active = false
        cancelWork()
    }

    fun clear() {
        pause()
        clearVideos()
        selected.clear()
        levels.clear()
        owner = null
        ticket = -1
        view.isVisible = false
        adapter.reset()
    }

    fun goBack(): Boolean {
        if (!canGoBack || !current()) return false
        cancelWork()
        if (showingMatches) {
            clearVideos()
        } else {
            selected.clear()
            levels.removeAt(levels.lastIndex)
        }
        showLevel()
        return true
    }

    private fun dp(value: Int): Int = (context.resources.displayMetrics.density * value + 0.5f).toInt()

    private fun button(text: Int, action: () -> Unit) = MaterialButton(context).apply {
        setText(text)
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun current(scope: TagScope? = owner, session: Long = ticket): Boolean = active && scope != null &&
        owner == scope && ticket == session && eligible(appContext, scope, session)

    private fun savePosition() {
        val level = levels.lastOrNull() ?: return
        val first = grid.findFirstVisibleItemPosition()
        if (first < 0) return
        level.position = first
        level.offset = grid.findViewByPosition(first)?.let(grid::getDecoratedTop) ?: 0
    }

    private fun cancelWork() {
        generation++
        pageJob?.cancel()
        pageJob = null
        actionJob?.cancel()
        actionJob = null
        dialog?.dismiss()
        dialog = null
    }

    private fun refresh() {
        if (!current()) return
        selected.clear()
        reload(levels.last().spec, levels.last().only)
    }

    private fun reload(spec: TagBrowseSpec, only: Boolean) {
        if (!current()) return
        cancelWork()
        for (index in levels.indices) {
            val old = levels[index]
            levels[index] = if (index == levels.lastIndex) Level(old.tag, pageSize, spec, only) else Level(old.tag, pageSize, old.spec, old.only)
        }
        showLevel()
    }

    private fun openTag(tag: CollectedTag) {
        if (!current() || levels.any { it.tag?.tagKey == tag.tagKey }) return
        savePosition()
        cancelWork()
        levels.last().pages.releasePages()
        selected.clear()
        levels.add(Level(tag, pageSize, TagBrowseSpec(sort = TagSort.MOST_OBSERVED), false))
        showLevel()
    }

    private fun showLevel() {
        val level = levels.last()
        failed = false
        title.text = level.tag?.let { context.getString(R.string.tags_local_related_title, it.label) }
            ?: context.getString(R.string.tags_collected_title)
        management.isVisible = true
        filters.isVisible = true
        provider.isVisible = true
        back.isVisible = level.tag != null
        matches.isVisible = true
        matches.isEnabled = selected.isNotEmpty()
        favorites.isChecked = level.only
        favorites.setIconResource(if (level.only) R.drawable.ic_material_switch_check else 0)
        list.isVisible = true
        if (level.spec.query.isNotEmpty()) title.append(" · " + level.spec.query)
        adapter.reset()
        grid.scrollToPositionWithOffset(level.position, level.offset)
        updateStatus(level)
        navigationChanged()
        if (level.pages.size == 0 && !level.pages.exhausted) {
            load(level, 0)
        } else {
            list.post { requestVisible() }
        }
    }

    private fun updateStatus(level: Level) {
        val collectionEnabled = owner?.let { TagCollector.isEnabled(context, it.profileId) } == true
        collection.setText(if (collectionEnabled) R.string.tags_collection_manage else R.string.tags_enable_collection)
        val message = when {
            failed -> R.string.tags_load_failed
            level.pages.size == 0 && !level.pages.exhausted -> R.string.tags_loading
            level.pages.size != 0 -> null
            level.spec.query.isNotEmpty() -> R.string.tags_no_filtered
            level.only -> R.string.tags_saved_empty
            level.tag != null -> R.string.tags_local_related_empty
            collectionEnabled -> R.string.tags_empty
            else -> R.string.tags_collection_explanation
        }
        saveFilter.isVisible = level.tag == null && message == R.string.tags_no_filtered && TagText.key(level.spec.query) != null
        status.isVisible = message != null
        message?.let(status::setText)
    }

    private fun requestVisible() {
        if (!active || showingMatches || pageJob != null || failed) return
        val level = levels.last()
        level.pages.pageToLoad(grid.findFirstVisibleItemPosition(), grid.findLastVisibleItemPosition())?.let { load(level, it) }
    }

    private fun load(level: Level, page: Int) {
        val scope = owner ?: return
        val session = ticket
        if (!current() || pageJob != null) return
        val after = level.pages.after(page)
        val expected = generation
        val limit = level.pages.pageSize
        val trail = levels.mapNotNull { it.tag?.tagKey }
        pageJob = lifecycle.launch {
            try {
                val (saved, rows) = withContext(Dispatchers.IO) {
                    if (!eligible(appContext, scope, session)) return@withContext null
                    val pinned = if (level.pages.size == 0) {
                        TagSavedStore.read(appContext, scope).filter { it.favorite }.associate { it.key to it.label }
                    } else {
                        level.favorites
                    }
                    val query = TagQueries.page(scope, level.spec, after, limit, pinned, level.only, trail)
                    pinned to TagIndexDatabase.get(appContext).observations().filteredPage(query)
                } ?: return@launch
                if (generation != expected || !current(scope, session) || levels.lastOrNull() !== level) return@launch
                if (level.pages.size == 0) {
                    level.favorites = saved
                    level.pages = TagPageWindow(level.spec.sort, limit, saved.keys)
                }
                val previousSize = level.pages.size
                if (level.pages.accept(page, rows)) {
                    val added = level.pages.size - previousSize
                    if (added > 0) {
                        adapter.notifyItemRangeInserted(previousSize, added)
                    } else if (rows.isNotEmpty()) {
                        adapter.notifyItemRangeChanged(page * limit, rows.size)
                    }
                } else {
                    failed = true
                }
                updateStatus(level)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == expected && current(scope, session) && levels.lastOrNull() === level) {
                    failed = true
                    updateStatus(level)
                }
            } finally {
                if (generation == expected && current(scope, session) && levels.lastOrNull() === level) {
                    pageJob = null
                    list.post { requestVisible() }
                }
            }
        }
    }

    private fun manageCollection() {
        val scope = owner ?: return
        if (!current() || actionJob != null) return
        val enabled = TagCollector.isEnabled(context, scope.profileId)
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.tags_collection_manage)
            .setMessage(R.string.tags_collection_explanation)
            .setPositiveButton(if (enabled) R.string.tags_collection_pause else R.string.tags_enable_collection) { _, _ ->
                if (current(scope) && TagCollector.setEnabled(context, scope.profileId, !enabled)) {
                    updateStatus(levels.last())
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.tags_collection_clear) { _, _ -> confirmClear(scope) }
            .show()
    }

    private fun confirmClear(scope: TagScope) {
        val session = ticket
        if (!current(scope, session)) return
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.tags_pause_clear)
            .setMessage(R.string.tags_pause_clear_help)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (!current(scope, session)) return@setPositiveButton
                val expected = generation
                actionJob = lifecycle.launch {
                    try {
                        val cleared = withContext(Dispatchers.IO) {
                            eligible(appContext, scope, session) && TagCollector.pauseAndClear(appContext, scope)
                        }
                        if (cleared && generation == expected && current(scope, session)) {
                            actionJob = null
                            levels.subList(1, levels.size).clear()
                            refresh()
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        if (generation == expected && current(scope, session)) {
                            failed = true
                            updateStatus(levels.last())
                        }
                    } finally {
                        if (generation == expected) actionJob = null
                    }
                }
            }.show()
    }

    private fun filter() {
        if (!current()) return
        val level = levels.last()
        val input = EditText(context).apply {
            setSingleLine()
            filters = arrayOf(InputFilter.LengthFilter(160))
            hint = context.getString(R.string.tags_search)
            setText(level.spec.query)
        }
        fun applyQuery(query: String) {
            selected.clear()
            reload(level.spec.copy(query = query), level.only)
        }
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.tags_provider_filter)
            .setView(input)
            .setPositiveButton(R.string.ok) { _, _ -> applyQuery(TagText.label(input.text.toString()).orEmpty()) }
            .setNeutralButton(R.string.tags_reset_filters) { _, _ -> applyQuery("") }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun sort() {
        if (!current()) return
        val level = levels.last()
        val choices = listOf(R.string.tags_sort_az, R.string.tags_sort_za, R.string.tags_sort_frequency, R.string.tags_sort_discovered, R.string.tags_sort_active)
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.tags_sort)
            .setSingleChoiceItems(choices.map(context::getString).toTypedArray(), level.spec.sort.ordinal) { picker, index ->
                picker.dismiss()
                reload(level.spec.copy(sort = TagSort.entries[index]), level.only)
            }
            .show()
    }

    private fun toggle(tag: CollectedTag) {
        if (!current()) return
        if (!selected.remove(tag.tagKey)) {
            if (selected.size == 8) {
                Toast.makeText(context, R.string.tags_provider_selection_limit, Toast.LENGTH_SHORT).show()
                return
            }
            selected.add(tag.tagKey)
        }
        matches.isEnabled = selected.isNotEmpty()
    }

    private fun tagMenu(tag: CollectedTag) {
        if (!current() || actionJob != null) return
        val pinned = tag.tagKey in levels.last().favorites
        val favorite = if (pinned) R.string.tags_remove_favorite else R.string.tags_add_favorite
        val options = listOf(favorite, R.string.tags_remove, R.string.tags_open_related)
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(tag.label)
            .setItems(options.map(context::getString).toTypedArray()) { _, index ->
                if (index == 2) openTag(tag) else edit(tag, pinned, index == 1)
            }.show()
    }

    private fun edit(tag: CollectedTag, pinned: Boolean, remove: Boolean) {
        val scope = owner ?: return
        val session = ticket
        val expected = generation
        if (!current() || actionJob != null) return
        actionJob = lifecycle.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    if (!eligible(appContext, scope, session)) return@withContext false
                    if ((!remove || pinned) && !TagSavedStore.toggle(appContext, scope, tag.label, true)) return@withContext false
                    if (remove && eligible(appContext, scope, session)) {
                        TagIndexDatabase.get(appContext).observations().removeTag(scope.profileId, scope.serviceKey, scope.instanceKey, tag.tagKey)
                    }
                    true
                }
                if (generation != expected || !current(scope, session)) return@launch
                if (saved) {
                    actionJob = null
                    val level = levels.last()
                    // Saved-only labels disappear from the main collection when unstarred.
                    if (remove || pinned && (level.only || tag.occurrences == 0L)) selected.remove(tag.tagKey)
                    reload(level.spec, level.only)
                } else {
                    Toast.makeText(context, R.string.tags_saved_limit, Toast.LENGTH_SHORT).show()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == expected && current()) Toast.makeText(context, R.string.tags_load_failed, Toast.LENGTH_SHORT).show()
            } finally {
                if (generation == expected) actionJob = null
            }
        }
    }

    private fun clearVideos() {
        showingMatches = false
        search.isVisible = false
        results.isVisible = false
        rows.clear()
        results.adapter = null
        results.layoutManager = null
        afterVideo = null
        videosDone = false
    }

    fun refreshVideoLayout() {
        val videos = results.adapter as? InfoListAdapter ?: return
        GridLayoutManagerHelper.preserveScrollPosition(results) {
            val mode = ThemeHelper.getItemViewMode(context)
            videos.setItemViewMode(mode)
            results.layoutManager = if (mode == ItemViewMode.GRID) {
                val width = context.resources.getDimensionPixelSize(R.dimen.video_item_grid_thumbnail_image_width) + dp(24)
                GridLayoutManagerHelper.create(results, width, GridLayoutManagerHelper.getPreferredSpanCount(context), videos::getSpanSizeLookup)
            } else {
                SuperScrollLayoutManager(context)
            }
            videos.notifyDataSetChanged()
        }
    }

    private fun showMatches() {
        if (!current() || selected.isEmpty()) return
        savePosition()
        cancelWork()
        showingMatches = true
        header.scrollTo(0, 0)
        management.isVisible = false
        filters.isVisible = false
        provider.isVisible = false
        matches.isVisible = false
        back.isVisible = true
        list.isVisible = false
        results.adapter = videoAdapter()
        refreshVideoLayout()
        results.isVisible = true
        title.setText(R.string.tags_local_matches)
        status.setText(R.string.tags_loading)
        status.isVisible = true
        navigationChanged()
        requestVideos()
    }

    private fun requestVideos() {
        if (!active || !showingMatches || videosDone || pageJob != null) return
        val videos = results.adapter as? InfoListAdapter ?: return
        val layout = results.layoutManager as? LinearLayoutManager ?: return
        if (layout.findLastVisibleItemPosition() < videos.itemCount - 10 || !current()) return
        val scope = owner ?: return
        val expected = generation
        val session = ticket
        val selection = LocalTagSelection(selected.toSet())
        val cursor = afterVideo
        pageJob = lifecycle.launch {
            try {
                val (page, items) = withContext(Dispatchers.IO) {
                    if (!eligible(appContext, scope, session)) return@withContext null
                    val page = TagIndexDatabase.get(appContext).observations().contentPage(
                        TagContentQueries.content(scope, TagBrowseSpec(), selection, cursor)
                    )
                    val streams = NewPipeDatabase.getInstance(appContext).streamDAO()
                    val safe = page.filter { scope.safePage(it.contentUrl, it.contentKey) }
                    val cached = streams.getStreamsByUrls(scope.serviceId, safe.map { it.contentUrl }).associateBy { it.url }
                    page to safe.map { row ->
                        val type = when (row.contentType) {
                            TagContentType.AUDIO.name -> StreamType.AUDIO_STREAM
                            TagContentType.LIVE.name -> StreamType.LIVE_STREAM
                            TagContentType.ENDED_LIVE.name -> StreamType.POST_LIVE_STREAM
                            else -> StreamType.VIDEO_STREAM
                        }
                        cached[row.contentUrl]?.toStreamInfoItem()
                            ?: StreamInfoItem(scope.serviceId, row.contentUrl, row.title, type).apply {
                                duration = row.durationSeconds ?: -1L
                            }
                    }
                } ?: return@launch
                if (generation != expected || !current(scope, session)) return@launch
                rows.putAll(page.associateBy { it.contentUrl })
                videos.addInfoItemList(items)
                afterVideo = page.lastOrNull()?.contentKey
                videosDone = page.size < TagObservationDao.PAGE_SIZE
                status.isVisible = videos.itemCount == 0
                search.isVisible = status.isVisible && videosDone
                if (videosDone) status.setText(R.string.tags_no_matching_content)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == expected && current()) {
                    videosDone = true
                    status.setText(R.string.tags_load_failed)
                    status.isVisible = true
                }
            } finally {
                if (generation == expected) {
                    pageJob = null
                    results.post { requestVideos() }
                }
            }
        }
    }

    private companion object {
        fun eligible(context: Context, scope: TagScope, ticket: Long): Boolean = IncognitoMode.isPublicSessionCurrent(context, ticket) && scope.isCurrent(context) &&
            ServiceHelper.getSelectedServiceId(context) == scope.serviceId
    }
}
