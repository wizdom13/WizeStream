/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.content.Context
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.util.ServiceHelper

internal class CollectedTagsPanel(
    private val context: Context,
    private val lifecycle: CoroutineScope,
    private val openProvider: () -> Unit,
    private val openVideo: (TagScope, TagContentRow) -> Unit,
    private val navigationChanged: () -> Unit
) {
    private class Level(val tag: CollectedTag?, pageSize: Int) {
        val pages = TagPageWindow(if (tag == null) TagSort.ALPHABETICAL else TagSort.MOST_OBSERVED, pageSize)
        var position = 0
        var offset = 0
    }

    private val appContext = context.applicationContext
    private val levels = ArrayList<Level>()
    private val grid = GridLayoutManager(context, 2)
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
    private val back = button(R.string.back) { goBack() }
    private val matches = button(R.string.tags_local_matches) { showMatches() }
    private val navigation = tagActionRow(dp(4), dp(8), back, matches)
    private val adapter = ChipsAdapter()
    private val list = RecyclerView(context).apply {
        layoutManager = grid
        adapter = this@CollectedTagsPanel.adapter
        addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = requestVisible()
        })
    }

    val view = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(8), dp(12), dp(8))
        addView(service)
        addView(tagActionRow(dp(4), dp(8), collection, button(R.string.tags_provider_refresh, ::refresh)))
        addView(provider)
        addView(navigation)
        addView(title)
        addView(status)
        addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        visibility = View.GONE
    }

    val canGoBack: Boolean get() = active && levels.size > 1

    fun start(scope: TagScope) {
        val nextSize = CollectedTagPaging.read(context)
        if (owner != scope || !IncognitoMode.isPublicSessionCurrent(context, ticket) || nextSize != pageSize) {
            clear()
            owner = scope
            ticket = IncognitoMode.capturePublicSession(context)
            pageSize = nextSize
            levels.add(Level(null, pageSize))
        }
        active = true
        service.text = context.getString(R.string.tags_home_service, ServiceHelper.getSelectedServiceName(context))
        provider.setText(if (BuiltInTagProviders.owns(ServiceList.YouTube)) R.string.tags_provider_search else R.string.tags_search_service)
        view.isVisible = true
        showLevel()
    }

    fun pause() {
        if (active) savePosition()
        active = false
        cancelWork()
    }

    fun clear() {
        pause()
        levels.clear()
        owner = null
        ticket = -1
        view.isVisible = false
        adapter.notifyDataSetChanged()
    }

    fun goBack(): Boolean {
        if (!canGoBack || !current()) return false
        cancelWork()
        levels.removeAt(levels.lastIndex)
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
        cancelWork()
        val old = levels.removeAt(levels.lastIndex)
        levels.add(Level(old.tag, pageSize))
        showLevel()
    }

    private fun openTag(tag: CollectedTag) {
        if (!current() || levels.any { it.tag?.tagKey == tag.tagKey }) return
        savePosition()
        cancelWork()
        levels.last().pages.releasePages()
        levels.add(Level(tag, pageSize))
        showLevel()
    }

    private fun showLevel() {
        val level = levels.last()
        failed = false
        title.text = level.tag?.let { context.getString(R.string.tags_local_related_title, it.label) }
            ?: context.getString(R.string.tags_collected_title)
        navigation.isVisible = level.tag != null
        adapter.notifyDataSetChanged()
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
            level.tag != null -> R.string.tags_local_related_empty
            collectionEnabled -> R.string.tags_empty
            else -> R.string.tags_collection_explanation
        }
        status.isVisible = message != null
        message?.let(status::setText)
    }

    private fun requestVisible() {
        if (!current() || pageJob != null || failed) return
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
                val rows = withContext(Dispatchers.IO) {
                    if (!eligible(appContext, scope, session)) return@withContext emptyList()
                    val spec = TagBrowseSpec()
                    val query = level.tag?.let {
                        TagContentQueries.related(scope, spec, LocalTagSelection(setOf(it.tagKey)), after, limit, trail)
                    } ?: TagQueries.page(scope, spec, after, limit)
                    TagIndexDatabase.get(appContext).observations().filteredPage(query)
                }
                if (generation != expected || !current(scope, session) || levels.lastOrNull() !== level) return@launch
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

    private fun showMatches(after: String? = null) {
        val scope = owner ?: return
        val level = levels.lastOrNull() ?: return
        val tag = level.tag ?: return
        val expected = generation
        val session = ticket
        if (!current(scope, session) || actionJob != null) return
        actionJob = lifecycle.launch {
            try {
                val rows = withContext(Dispatchers.IO) {
                    if (!eligible(appContext, scope, session)) return@withContext emptyList()
                    TagIndexDatabase.get(appContext).observations().contentPage(
                        TagContentQueries.content(scope, TagBrowseSpec(), LocalTagSelection(setOf(tag.tagKey)), after)
                    )
                }
                if (generation != expected || !current(scope, session) || levels.lastOrNull() !== level) return@launch
                val builder = MaterialAlertDialogBuilder(context).setTitle(tag.label).setNegativeButton(R.string.cancel, null)
                if (rows.isEmpty()) {
                    builder.setMessage(R.string.tags_no_matching_content)
                } else {
                    builder.setItems(rows.map { it.title }.toTypedArray()) { _, index ->
                        val result = rows[index]
                        if (current(scope, session) && TagCollector.safePage(result.contentUrl, result.contentKey)) {
                            openVideo(scope, result)
                        }
                    }
                    if (rows.size == TagObservationDao.PAGE_SIZE) {
                        builder.setPositiveButton(R.string.tags_next_page) { _, _ -> showMatches(rows.last().contentKey) }
                    }
                }
                dialog = builder.show()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == expected && current(scope, session)) {
                    status.setText(R.string.tags_load_failed)
                    status.isVisible = true
                }
            } finally {
                if (generation == expected && current(scope, session) && levels.lastOrNull() === level) actionJob = null
            }
        }
    }

    private inner class ChipsAdapter : RecyclerView.Adapter<ChipHolder>() {
        override fun getItemCount(): Int = levels.lastOrNull()?.pages?.size ?: 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChipHolder = ChipHolder(
            Chip(parent.context).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                ensureAccessibleTouchTarget(dp(48))
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
        )

        override fun onBindViewHolder(holder: ChipHolder, position: Int) {
            val tag = levels.lastOrNull()?.pages?.item(position)
            holder.chip.text = tag?.label
            holder.chip.isEnabled = tag != null
            holder.chip.setOnClickListener(if (tag == null) null else View.OnClickListener { openTag(tag) })
        }
    }

    private class ChipHolder(val chip: Chip) : RecyclerView.ViewHolder(chip)

    private companion object {
        fun eligible(context: Context, scope: TagScope, ticket: Long): Boolean = IncognitoMode.isPublicSessionCurrent(context, ticket) && scope.isCurrent(context) &&
            ServiceHelper.getSelectedServiceId(context) == scope.serviceId
    }
}
