/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.content.SharedPreferences
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ServiceHelper

/** Service-scoped local observations and explicitly requested native plugin catalogs. */
class TagsHomeFragment : Fragment() {
    private var serviceTitle: TextView? = null
    private var status: TextView? = null
    private var control: MaterialButton? = null
    private var filterControl: MaterialButton? = null
    private var providerControl: MaterialButton? = null
    private var providerBrowser: NativePluginTagBrowser? = null
    private var spec = TagBrowseSpec()
    private var filterScope: TagScope? = null
    private var facetJob: Job? = null
    private var list: RecyclerView? = null
    private var adapter: ChipsAdapter? = null
    private var window = TagPageWindow()
    private var owner: TagScope? = null
    private var job: Job? = null
    private var generation = 0L
    private var privacyTicket = -1L
    private var filterDialog: androidx.appcompat.app.AlertDialog? = null
    private var started = false
    private var prefs: SharedPreferences? = null
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        val context = context
        if (context != null) {
            val changed = key == IncognitoMode.KEY ||
                key == ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY ||
                key == context.getString(R.string.current_service_key) ||
                org.schabi.newpipe.util.ContentBlockingHelper.isPreferenceKey(context, key)
            if (changed) {
                list?.post {
                    if (started) reset()
                }
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val context = inflater.context
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (12 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
            org.schabi.newpipe.themes.LiquidUiBindings.surface(this, 20f)
            serviceTitle = TextView(context).also { addView(it) }
            status = TextView(context).also { addView(it) }
            control = MaterialButton(context).also { addView(it) }
            filterControl = MaterialButton(context).also { addView(it) }
            providerControl = MaterialButton(context).also { addView(it) }
            control?.let(org.schabi.newpipe.themes.LiquidMotion::bindPress)
            filterControl?.let(org.schabi.newpipe.themes.LiquidMotion::bindPress)
            providerControl?.let(org.schabi.newpipe.themes.LiquidMotion::bindPress)
            list = RecyclerView(context).also { recycler ->
                val grid = GridLayoutManager(context, 4)
                grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                    override fun getSpanSize(position: Int): Int {
                        val length = window.item(position)?.label?.length ?: return 2
                        return when {
                            length > 26 -> 4
                            length > 14 -> 3
                            else -> 2
                        }
                    }
                }
                recycler.layoutManager = grid
                recycler.adapter = ChipsAdapter().also { adapter = it }
                recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = requestVisible()
                })
                addView(recycler, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            }
        }
    }

    override fun onStart() {
        super.onStart()
        started = true
        prefs = PreferenceManager.getDefaultSharedPreferences(requireContext()).also {
            it.registerOnSharedPreferenceChangeListener(listener)
        }
        reset()
    }

    override fun onResume() {
        super.onResume()
        if (started && !isCurrent()) reset()
    }

    override fun onStop() {
        started = false
        prefs?.unregisterOnSharedPreferenceChangeListener(listener)
        prefs = null
        retire()
        super.onStop()
    }

    override fun onDestroyView() {
        retire()
        list?.adapter = null
        list = null
        adapter = null
        serviceTitle = null
        status = null
        control = null
        filterControl = null
        providerControl = null
        super.onDestroyView()
    }

    private fun retire() {
        generation++
        providerBrowser?.close()
        providerBrowser = null
        job?.cancel()
        job = null
        owner = null
        privacyTicket = -1L
        filterDialog?.dismiss()
        filterDialog = null
        facetJob?.cancel()
        facetJob = null
        contentJob?.cancel()
        contentJob = null
        contentDialog?.dismiss()
        contentDialog = null
        window = TagPageWindow(spec.sort)
        adapter?.notifyDataSetChanged()
    }

    private fun isCurrent(): Boolean {
        val context = context ?: return false
        val scope = owner ?: return false
        return started && IncognitoMode.isPublicSessionCurrent(context, privacyTicket) && TagAccessPolicy.permits(context) &&
            ServiceHelper.getSelectedServiceId(context) == scope.serviceId && scope.isCurrent(context) &&
            TagCollector.isEnabled(context, scope.profileId)
    }

    private fun reset() {
        retire()
        val context = context ?: return
        serviceTitle?.text = getString(R.string.tags_home_service, ServiceHelper.getSelectedServiceName(context))
        control?.visibility = View.GONE
        filterControl?.visibility = View.GONE
        providerControl?.visibility = View.GONE
        if (!started || IncognitoMode.isEnabled(context) || KidsMode.isEnabled(context)) {
            spec = TagBrowseSpec()
            filterScope = null
            status?.setText(R.string.tags_private_unavailable)
            return
        }
        if (!TagAccessPolicy.permits(context)) {
            spec = TagBrowseSpec()
            filterScope = null
            status?.setText(R.string.tags_blocking_unavailable)
            return
        }
        val scope = TagScope.capture(context, ServiceHelper.getSelectedServiceId(context))
        if (scope == null || !scope.isCurrent(context)) {
            status?.setText(R.string.tags_service_unavailable)
            return
        }
        providerBrowser = NativePluginTagBrowser.create(this, scope)
        providerControl?.apply {
            if (providerBrowser != null) {
                visibility = View.VISIBLE
                setText(R.string.tags_provider_browse)
                setOnClickListener { providerBrowser?.open() }
            }
        }
        if (!TagCollector.isEnabled(context, scope.profileId)) {
            status?.setText(R.string.tags_collection_explanation)
            control?.apply {
                visibility = View.VISIBLE
                setText(R.string.tags_enable_collection)
                setOnClickListener {
                    filterDialog = MaterialAlertDialogBuilder(context)
                        .setTitle(R.string.tags_enable_collection)
                        .setMessage(R.string.tags_collection_explanation)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.tags_enable_collection) { _, _ ->
                            if (TagCollector.setEnabled(context, scope.profileId, true)) reset()
                        }.show()
                }
            }
            return
        }
        if (filterScope != scope) {
            spec = TagBrowseSpec()
            filterScope = scope
            window = TagPageWindow(spec.sort)
        }
        owner = scope
        privacyTicket = IncognitoMode.capturePublicSession(context)
        filterControl?.apply {
            visibility = View.VISIBLE
            setText(R.string.tags_filters)
            setOnClickListener { showFilters() }
        }
        control?.apply {
            visibility = View.VISIBLE
            setText(R.string.tags_refresh)
            setOnClickListener { reset() }
        }
        status?.setText(R.string.tags_loading)
        load(0)
    }

    private fun requestVisible() {
        if (!isCurrent() || job != null) return
        val grid = list?.layoutManager as? GridLayoutManager ?: return
        val first = grid.findFirstVisibleItemPosition().coerceAtLeast(0)
        val last = grid.findLastVisibleItemPosition().coerceAtLeast(first)
        if (window.size > 0) {
            for (page in first / TagPageWindow.PAGE..last / TagPageWindow.PAGE) {
                if (page < window.nextPage && !window.hasPage(page)) {
                    load(page)
                    return
                }
            }
        }
        if (!window.exhausted && (window.size == 0 || last >= window.size - 20)) load(window.nextPage)
    }

    private fun load(page: Int) {
        val scope = owner ?: return
        if (!isCurrent() || job != null || page > window.nextPage || window.hasPage(page)) return
        val after = window.after(page)
        val request = spec
        val expectedGeneration = generation
        val appContext = requireContext().applicationContext
        job = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val rows = withContext(Dispatchers.IO) {
                    if (!scope.isCurrent(appContext) || IncognitoMode.isEnabled(appContext)) {
                        emptyList()
                    } else {
                        TagIndexDatabase.get(appContext).observations().filteredPage(TagQueries.page(scope, request, after))
                    }
                }
                if (generation != expectedGeneration || !isCurrent()) return@launch
                val oldSize = window.size
                if (!window.accept(page, rows)) {
                    job = null
                    reset()
                    return@launch
                }
                if (window.size > oldSize) {
                    adapter?.notifyItemRangeInserted(oldSize, window.size - oldSize)
                } else if (rows.isNotEmpty()) {
                    adapter?.notifyItemRangeChanged(page * TagPageWindow.PAGE, rows.size)
                }
                status?.setText(if (window.size == 0) R.string.tags_empty else R.string.tags_collected_source)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (generation == expectedGeneration) status?.setText(R.string.tags_load_failed)
            } finally {
                if (generation == expectedGeneration) job = null
            }
        }
    }

    private fun confirmClear(scope: TagScope) {
        if (!isCurrent() || owner != scope) return
        val context = requireContext().applicationContext
        val expected = generation
        filterDialog = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.tags_pause_clear)
            .setMessage(R.string.tags_pause_clear_help).setNegativeButton(R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (generation != expected || !isCurrent() || owner != scope) return@setPositiveButton
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        val cleared = withContext(Dispatchers.IO) { TagCollector.pauseAndClear(context, scope) }
                        if (generation == expected && cleared) reset()
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        if (generation == expected) status?.setText(R.string.tags_load_failed)
                    }
                }
            }.show()
    }

    private fun applyFilters(next: TagBrowseSpec) {
        if (!isCurrent()) return
        spec = next
        reset()
    }

    private fun showFilters() {
        val scope = owner ?: return
        if (!isCurrent()) return
        val context = requireContext()
        val expected = generation
        val actions = mutableListOf<Pair<Int, () -> Unit>>()
        actions.add(R.string.tags_search to { editText(R.string.tags_search, spec.query, 160) { applyFilters(spec.copy(query = it)) } })
        actions.add(R.string.tags_sort to ::showSort)
        val facets = listOf(
            TagFacet.TAG_LANGUAGE to R.string.tags_tag_language,
            TagFacet.CONTENT_LANGUAGE to R.string.tags_content_language,
            TagFacet.CATALOG_COUNTRY to R.string.tags_catalog_country,
            TagFacet.CONTENT_COUNTRY to R.string.tags_content_country,
            TagFacet.CATEGORY to R.string.tags_category,
            TagFacet.CONTENT_TYPE to R.string.tags_content_type
        )
        for ((facet, label) in facets) {
            actions.add(label to { showFacet(facet, getString(label)) })
        }
        actions.add(R.string.tags_publication to ::showDates)
        actions.add(R.string.tags_duration to ::showDurations)
        actions.add(
            R.string.tags_save_preset to {
                editText(R.string.tags_save_preset, "", 40) {
                    if (isCurrent() && TagPresetStore.save(context, scope, it, spec)) status?.setText(R.string.tags_preset_saved)
                }
            }
        )
        actions.add(R.string.tags_load_preset to { showPresetChoices(scope, true) })
        actions.add(R.string.tags_delete_preset to { showPresetChoices(scope, false) })
        actions.add(R.string.tags_saved_topics to ::showSavedTopics)
        actions.add(R.string.tags_pause_clear to { confirmClear(scope) })
        actions.add(R.string.tags_reset_filters to { applyFilters(TagBrowseSpec()) })
        filterDialog = MaterialAlertDialogBuilder(context).setTitle(R.string.tags_filters)
            .setItems(actions.map { getString(it.first) }.toTypedArray()) { _, which ->
                if (generation == expected && isCurrent() && owner == scope) actions[which].second()
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun showPresetChoices(scope: TagScope, load: Boolean) {
        if (!isCurrent() || owner != scope) return
        val context = requireContext()
        val expected = generation
        val presets = TagPresetStore.read(context, scope)
        if (presets.isEmpty()) return
        val names = presets.keys.toTypedArray()
        filterDialog = MaterialAlertDialogBuilder(context)
            .setTitle(if (load) R.string.tags_load_preset else R.string.tags_delete_preset)
            .setItems(names) { _, index ->
                if (generation == expected && isCurrent() && owner == scope) {
                    if (load) {
                        applyFilters(checkNotNull(presets[names[index]]))
                    } else {
                        TagPresetStore.delete(context, scope, names[index])
                    }
                }
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun editText(title: Int, initial: String, maxLength: Int, action: (String) -> Unit) {
        val edit = EditText(requireContext()).apply {
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(maxLength))
            setText(initial)
        }
        val expected = generation
        filterDialog = MaterialAlertDialogBuilder(requireContext()).setTitle(title).setView(edit)
            .setNegativeButton(R.string.cancel, null).setPositiveButton(android.R.string.ok) { _, _ ->
                if (generation == expected && isCurrent()) action(edit.text.toString().trim().filterNot(Char::isISOControl))
            }.show()
    }

    private fun showSort() {
        val sorts = TagSort.entries
        val labels = listOf(
            R.string.tags_sort_az,
            R.string.tags_sort_za,
            R.string.tags_sort_frequency,
            R.string.tags_sort_discovered,
            R.string.tags_sort_active
        ).map(::getString)
        filterDialog = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.tags_sort)
            .setSingleChoiceItems(labels.toTypedArray(), sorts.indexOf(spec.sort)) { dialog, which ->
                dialog.dismiss()
                applyFilters(spec.copy(sort = sorts[which]))
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun showFacet(facet: TagFacet, title: String) {
        val scope = owner ?: return
        val expected = generation
        val context = requireContext().applicationContext
        val request = spec
        facetJob?.cancel()
        facetJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val rows = withContext(Dispatchers.IO) {
                    TagIndexDatabase.get(context).observations().facetValues(TagQueries.facet(scope, request, facet))
                }
                if (generation != expected || !isCurrent()) return@launch
                val selected = request.facets[facet].orEmpty().toMutableSet()
                val options = (selected + rows.map { it.value }).toList()
                val labels = options.map { facetLabel(facet, it) }.toTypedArray()
                filterDialog = MaterialAlertDialogBuilder(requireContext()).setTitle(title)
                    .setMultiChoiceItems(labels, BooleanArray(options.size) { options[it] in selected }) { dialog, index, checked ->
                        if (!checked) {
                            selected.remove(options[index])
                        } else if (selected.size < 8) {
                            selected.add(options[index])
                        } else {
                            (dialog as androidx.appcompat.app.AlertDialog).listView.setItemChecked(index, false)
                        }
                    }.setNegativeButton(R.string.cancel, null).setNeutralButton(R.string.tags_reset_filters) { _, _ ->
                        if (generation == expected) applyFilters(spec.copy(facets = spec.facets - facet))
                    }.setPositiveButton(android.R.string.ok) { _, _ ->
                        if (generation == expected) applyFilters(spec.copy(facets = spec.facets + (facet to selected.toSet())))
                    }.show()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (generation == expected) status?.setText(R.string.tags_load_failed)
            }
        }
    }

    private fun facetLabel(facet: TagFacet, value: String?): String {
        if (value == null) return getString(R.string.tags_unknown)
        if (facet != TagFacet.CONTENT_TYPE) return value
        val label = when (value) {
            TagContentType.VIDEO.name -> R.string.tags_type_video
            TagContentType.SHORT.name -> R.string.tags_type_short
            TagContentType.AUDIO.name -> R.string.tags_type_audio
            TagContentType.LIVE.name -> R.string.tags_type_live
            TagContentType.ENDED_LIVE.name -> R.string.tags_type_ended_live
            else -> R.string.tags_unknown
        }
        return getString(label)
    }

    private fun showDates() {
        val expected = generation
        val labels = listOf(
            R.string.tags_any_date,
            R.string.tags_today,
            R.string.tags_past_week,
            R.string.tags_past_month,
            R.string.tags_past_year,
            R.string.tags_unknown,
            R.string.tags_custom_range
        ).map(::getString)
        filterDialog = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.tags_publication)
            .setItems(labels.toTypedArray()) { _, which ->
                if (generation != expected || !isCurrent()) return@setItems
                if (which == 6) {
                    val zone = java.time.ZoneOffset.UTC
                    val from = spec.publicationFrom?.let { java.time.Instant.ofEpochMilli(it).atOffset(zone).toLocalDate().toString() }.orEmpty()
                    val through = spec.publicationUntil?.let { java.time.Instant.ofEpochMilli(it).atOffset(zone).toLocalDate().minusDays(1).toString() }.orEmpty()
                    rangeDialog(
                        R.string.tags_publication,
                        R.string.tags_date_from,
                        R.string.tags_date_through,
                        from,
                        through,
                        false,
                        TagContentMetadata::publicationRange
                    ) { range ->
                        applyFilters(spec.copy(publicationFrom = range.first, publicationUntil = range.second, unknownPublication = false))
                    }
                    return@setItems
                }
                val now = java.time.LocalDate.now(java.time.ZoneOffset.UTC)
                val days = listOf(0L, 0L, 6L, 29L, 364L, 0L)
                val from = if (which in 1..4) now.minusDays(days[which]).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() else null
                val until = if (from != null) now.plusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() else null
                applyFilters(spec.copy(publicationFrom = from, publicationUntil = until, unknownPublication = which == 5))
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun showDurations() {
        val expected = generation
        val labels = listOf(R.string.tags_any_duration, R.string.tags_unknown, R.string.tags_custom_range).map(::getString)
        filterDialog = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.tags_duration)
            .setItems(labels.toTypedArray()) { _, which ->
                if (generation != expected || !isCurrent()) return@setItems
                if (which == 2) {
                    rangeDialog(
                        R.string.tags_duration,
                        R.string.tags_duration_from,
                        R.string.tags_duration_through,
                        spec.durationFrom?.div(60)?.toString().orEmpty(),
                        spec.durationThrough?.div(60)?.toString().orEmpty(),
                        true,
                        TagContentMetadata::durationRange
                    ) { range ->
                        applyFilters(spec.copy(durationFrom = range.first, durationThrough = range.second, unknownDuration = false))
                    }
                } else {
                    applyFilters(spec.copy(durationFrom = null, durationThrough = null, unknownDuration = which == 1))
                }
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun rangeDialog(
        title: Int,
        firstHint: Int,
        secondHint: Int,
        firstValue: String,
        secondValue: String,
        numeric: Boolean,
        parse: (String, String) -> Pair<Long?, Long?>,
        apply: (Pair<Long?, Long?>) -> Unit
    ) {
        val context = requireContext()
        val expected = generation
        fun field(hint: Int, value: String): EditText = EditText(context).apply {
            setHint(hint)
            isSingleLine = true
            inputType = if (numeric) android.text.InputType.TYPE_CLASS_NUMBER else android.text.InputType.TYPE_CLASS_DATETIME or android.text.InputType.TYPE_DATETIME_VARIATION_DATE
            filters = arrayOf(android.text.InputFilter.LengthFilter(10))
            setText(value)
        }
        val first = field(firstHint, firstValue)
        val second = field(secondHint, secondValue)
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
            addView(first)
            addView(second)
        }
        val dialog = MaterialAlertDialogBuilder(context).setTitle(title).setView(layout)
            .setNegativeButton(R.string.cancel, null).setPositiveButton(android.R.string.ok, null).show()
        filterDialog = dialog
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (generation != expected || !isCurrent()) {
                dialog.dismiss()
                return@setOnClickListener
            }
            val range = runCatching { parse(first.text.toString(), second.text.toString()) }.getOrNull()
            if (range == null) {
                second.error = getString(R.string.tags_invalid_range)
                return@setOnClickListener
            }
            dialog.dismiss()
            apply(range)
        }
    }

    private fun showTagActions(label: String, key: String) {
        val scope = owner ?: return
        if (!isCurrent()) return
        val expected = generation
        val entry = TagSavedStore.read(requireContext(), scope).firstOrNull { it.key == key }
        val actions = listOf(
            if (entry?.favorite == true) R.string.tags_remove_favorite else R.string.tags_add_favorite,
            if (entry?.followed == true) R.string.tags_unfollow else R.string.tags_follow,
            R.string.tags_open_matches
        ).map { getString(it) }
        contentDialog = MaterialAlertDialogBuilder(requireContext()).setTitle(label)
            .setItems(actions.toTypedArray()) { _, index ->
                if (generation != expected || !isCurrent() || owner != scope) return@setItems
                if (index == 2) {
                    browseTagContent(label, LocalTagSelection(setOf(key)), emptyList())
                } else {
                    val saved = TagSavedStore.toggle(requireContext(), scope, label, index == 0)
                    status?.setText(if (saved) R.string.tags_saved_updated else R.string.tags_saved_limit)
                }
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun showSavedTopics() {
        val scope = owner ?: return
        val expected = generation
        if (!isCurrent()) return
        val actions = listOf(R.string.tags_favorites, R.string.tags_followed, R.string.tags_recommended_topics)
        contentDialog = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.tags_saved_topics)
            .setItems(actions.map { getString(it) }.toTypedArray()) { _, index ->
                if (!isCurrent() || generation != expected || owner != scope) return@setItems
                val entries = TagSavedStore.read(requireContext(), scope)
                val selected = if (index == 0) entries.filter { it.favorite } else entries.filter { it.followed }
                if (index == 2) {
                    if (!org.schabi.newpipe.learning.LearningMode.isEnabled(requireContext())) {
                        contentDialog = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.tags_recommended_topics)
                            .setMessage(R.string.tags_learning_required).setPositiveButton(android.R.string.ok, null).show()
                    } else {
                        chooseFollowedSeeds(selected)
                    }
                } else {
                    showSavedList(actions[index], selected)
                }
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun showSavedList(title: Int, entries: List<TagSavedStore.Saved>) {
        if (!isCurrent()) return
        val expected = generation
        val builder = MaterialAlertDialogBuilder(requireContext()).setTitle(title).setNegativeButton(R.string.cancel, null)
        if (entries.isEmpty()) {
            builder.setMessage(R.string.tags_saved_empty)
        } else {
            builder.setItems(entries.map { it.label }.toTypedArray()) { _, index ->
                if (generation == expected && isCurrent()) showTagActions(entries[index].label, entries[index].key)
            }
        }
        contentDialog = builder.show()
    }

    private fun chooseFollowedSeeds(entries: List<TagSavedStore.Saved>) {
        if (entries.isEmpty()) {
            showSavedList(R.string.tags_followed, entries)
            return
        }
        val selected = LinkedHashSet<String>()
        val expected = generation
        contentDialog = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.tags_choose_seeds)
            .setMultiChoiceItems(entries.map { it.label }.toTypedArray(), BooleanArray(entries.size)) { dialog, index, checked ->
                val key = entries[index].key
                if (!checked) {
                    selected.remove(key)
                } else if (selected.size < 8) {
                    selected.add(key)
                } else {
                    (dialog as androidx.appcompat.app.AlertDialog).listView.setItemChecked(index, false)
                }
            }.setNegativeButton(R.string.cancel, null).setPositiveButton(android.R.string.ok) { _, _ ->
                if (generation == expected && isCurrent() && selected.isNotEmpty()) recommendedTopics(selected.toSet())
            }.show()
    }

    private fun recommendedTopics(seeds: Set<String>) {
        val scope = owner ?: return
        if (!isCurrent() || !org.schabi.newpipe.learning.LearningMode.isEnabled(requireContext())) return
        val expected = generation
        val context = requireContext().applicationContext
        contentJob?.cancel()
        contentJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val related = withContext(Dispatchers.IO) {
                    TagIndexDatabase.get(context).observations().filteredPage(
                        TagContentQueries.related(scope, TagBrowseSpec(), LocalTagSelection(seeds, requireAll = false))
                    )
                }
                if (generation != expected || !isCurrent() || !org.schabi.newpipe.learning.LearningMode.isEnabled(requireContext())) return@launch
                val builder = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.tags_recommended_topics)
                    .setNegativeButton(R.string.cancel, null)
                if (related.isEmpty()) {
                    builder.setMessage(R.string.tags_saved_empty)
                } else {
                    builder.setItems(related.map { it.label }.toTypedArray()) { _, index ->
                        if (generation == expected && isCurrent()) openTag(related[index])
                    }
                }
                contentDialog = builder.show()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (generation == expected) status?.setText(R.string.tags_load_failed)
            }
        }
    }

    private var contentJob: Job? = null
    private var contentDialog: androidx.appcompat.app.AlertDialog? = null

    private fun openTag(tag: CollectedTag) {
        if (!isCurrent()) return
        browseTagContent(tag.label, LocalTagSelection(setOf(tag.tagKey)), emptyList())
    }

    private fun browseTagContent(title: String, selection: LocalTagSelection, previous: List<String?>) {
        val scope = owner ?: return
        if (!isCurrent()) return
        val expected = generation
        val request = spec
        val context = requireContext().applicationContext
        contentJob?.cancel()
        contentDialog?.dismiss()
        contentJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val (items, related) = withContext(Dispatchers.IO) {
                    val dao = TagIndexDatabase.get(context).observations()
                    dao.contentPage(TagContentQueries.content(scope, request, selection, previous.lastOrNull())) to
                        dao.filteredPage(TagContentQueries.related(scope, request, selection))
                }
                if (generation != expected || !isCurrent()) return@launch
                val relatedLabels = related.map { getString(R.string.tags_related_label, it.label) }
                val labels = items.map { it.title } + relatedLabels
                val builder = MaterialAlertDialogBuilder(requireContext()).setTitle(title)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.tags_search_service) { _, _ ->
                        if (isCurrent() && owner == scope) {
                            org.schabi.newpipe.util.NavigationHelper.openSearchFragment(
                                requireActivity().supportFragmentManager,
                                scope.serviceId,
                                title
                            )
                        }
                    }
                if (labels.isEmpty()) {
                    builder.setMessage(R.string.tags_no_matching_content)
                } else {
                    builder.setItems(labels.toTypedArray()) { _, index ->
                        if (!isCurrent() || owner != scope || generation != expected) return@setItems
                        if (index >= items.size) {
                            val tag = related[index - items.size]
                            showTagCombination(title, selection, tag)
                        } else {
                            val item = items[index]
                            if (TagCollector.safePage(item.contentUrl, item.contentKey)) {
                                org.schabi.newpipe.util.NavigationHelper.openVideoDetailFragment(
                                    requireContext(),
                                    requireActivity().supportFragmentManager,
                                    scope.serviceId,
                                    item.contentUrl,
                                    item.title,
                                    null,
                                    false
                                )
                            }
                        }
                    }
                }
                if (items.size == 100 || previous.isNotEmpty()) {
                    builder.setNeutralButton(R.string.tags_pages) { _, _ ->
                        if (!isCurrent() || owner != scope) return@setNeutralButton
                        val actions = mutableListOf<String>()
                        val cursors = mutableListOf<List<String?>>()
                        if (previous.isNotEmpty()) {
                            actions.add(getString(R.string.tags_previous_page))
                            cursors.add(previous.dropLast(1))
                        }
                        if (items.size == 100) {
                            actions.add(getString(R.string.tags_next_page))
                            cursors.add(previous + items.last().contentKey)
                        }
                        contentDialog = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.tags_pages)
                            .setItems(actions.toTypedArray()) { _, index ->
                                if (generation == expected) browseTagContent(title, selection, cursors[index])
                            }.setNegativeButton(R.string.cancel, null).show()
                    }
                }
                contentDialog = builder.show()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (generation == expected) status?.setText(R.string.tags_load_failed)
            }
        }
    }

    private fun showTagCombination(title: String, selection: LocalTagSelection, related: CollectedTag) {
        if (!isCurrent()) return
        val expected = generation
        val labels = listOf(
            R.string.tags_open_related,
            R.string.tags_match_all,
            R.string.tags_match_any,
            R.string.tags_exclude_related
        ).map { getString(it) }
        contentDialog = MaterialAlertDialogBuilder(requireContext()).setTitle(related.label)
            .setItems(labels.toTypedArray()) { _, which ->
                if (generation != expected || !isCurrent()) return@setItems
                val next = when (which) {
                    0 -> LocalTagSelection(setOf(related.tagKey))

                    1, 2 -> {
                        if (selection.include.size >= 8) return@setItems
                        selection.copy(
                            include = selection.include + related.tagKey,
                            requireAll = which == 1
                        )
                    }

                    else -> {
                        if (selection.exclude.size >= 8) return@setItems
                        selection.copy(exclude = selection.exclude + related.tagKey)
                    }
                }
                browseTagContent(if (which == 0) related.label else title, next, emptyList())
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private inner class ChipsAdapter : RecyclerView.Adapter<ChipsAdapter.Holder>() {
        inner class Holder(val chip: Chip) : RecyclerView.ViewHolder(chip)
        override fun getItemCount(): Int = window.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val chip = LayoutInflater.from(parent.context).inflate(R.layout.chip, parent, false) as Chip
            chip.isCheckable = false
            chip.maxLines = 1
            chip.ellipsize = android.text.TextUtils.TruncateAt.END
            return Holder(chip)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val tag = window.item(position)
            holder.chip.text = tag?.label ?: getString(R.string.tags_loading)
            holder.chip.isEnabled = tag != null
            holder.chip.setOnClickListener(if (tag == null) null else View.OnClickListener { openTag(tag) })
            holder.chip.setOnLongClickListener(
                if (tag == null) {
                    null
                } else {
                    View.OnLongClickListener {
                        showTagActions(tag.label, tag.tagKey)
                        true
                    }
                }
            )
            if (tag == null) list?.post { requestVisible() }
        }
    }
}
