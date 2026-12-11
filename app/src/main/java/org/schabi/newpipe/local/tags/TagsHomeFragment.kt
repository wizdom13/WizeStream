/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.content.SharedPreferences
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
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

/** A local-only, service-scoped catalog. Native providers will use a separate worker session. */
class TagsHomeFragment : Fragment() {
    private var serviceTitle: TextView? = null
    private var status: TextView? = null
    private var control: MaterialButton? = null
    private var list: RecyclerView? = null
    private var adapter: ChipsAdapter? = null
    private var window = TagPageWindow()
    private var owner: TagScope? = null
    private var job: Job? = null
    private var generation = 0L
    private var started = false
    private var prefs: SharedPreferences? = null
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        list?.post {
            if (started && (!isCurrent() || owner == null)) reset()
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val context = inflater.context
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (12 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
            serviceTitle = TextView(context).also { addView(it) }
            status = TextView(context).also { addView(it) }
            control = MaterialButton(context).also { addView(it) }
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
        super.onDestroyView()
    }

    private fun retire() {
        generation++
        job?.cancel()
        job = null
        owner = null
        window = TagPageWindow()
        adapter?.notifyDataSetChanged()
    }

    private fun isCurrent(): Boolean {
        val context = context ?: return false
        val scope = owner ?: return false
        return started && !IncognitoMode.isEnabled(context) && !KidsMode.isEnabled(context) &&
            ServiceHelper.getSelectedServiceId(context) == scope.serviceId && scope.isCurrent(context) &&
            TagCollector.isEnabled(context, scope.profileId)
    }

    private fun reset() {
        retire()
        val context = context ?: return
        serviceTitle?.text = getString(R.string.tags_home_service, ServiceHelper.getSelectedServiceName(context))
        control?.visibility = View.GONE
        if (!started || IncognitoMode.isEnabled(context) || KidsMode.isEnabled(context)) {
            status?.setText(R.string.tags_private_unavailable)
            return
        }
        val scope = TagScope.capture(context, ServiceHelper.getSelectedServiceId(context))
        if (scope == null || !scope.isCurrent(context)) {
            status?.setText(R.string.tags_service_unavailable)
            return
        }
        if (!TagCollector.isEnabled(context, scope.profileId)) {
            status?.setText(R.string.tags_collection_explanation)
            control?.apply {
                visibility = View.VISIBLE
                setText(R.string.tags_enable_collection)
                setOnClickListener {
                    MaterialAlertDialogBuilder(context)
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
        owner = scope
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
        val expectedGeneration = generation
        val appContext = requireContext().applicationContext
        job = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val rows = withContext(Dispatchers.IO) {
                    if (!scope.isCurrent(appContext) || IncognitoMode.isEnabled(appContext)) {
                        emptyList()
                    } else {
                        TagIndexDatabase.get(appContext).observations().readPage(
                            scope.profileId,
                            scope.serviceKey,
                            scope.instanceKey,
                            "",
                            after,
                            TagPageWindow.PAGE
                        )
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

    private fun openTag(tag: CollectedTag) {
        if (!isCurrent()) return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(tag.label)
            .setMessage(getString(R.string.tags_local_occurrences, tag.occurrences))
            .setPositiveButton(android.R.string.ok, null)
            .show()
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
            if (tag == null) list?.post { requestVisible() }
        }
    }
}
