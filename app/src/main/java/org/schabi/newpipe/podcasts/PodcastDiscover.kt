/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.podcasts

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.settings.tabs.PodcastHome
import org.schabi.newpipe.util.ThemeHelper

interface PodcastSections {
    val showChart: Int? get() = null
    val episodeChart: Int? get() = null
}

class PodcastDiscover : Fragment() {
    private var loading: Job? = null
    private var opening: Job? = null
    private var previous: Pair<String, List<String>>? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = inflater.context
        val pad = (16 * resources.displayMetrics.density).toInt()
        return ScrollView(context).apply {
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(pad, pad, pad, pad)
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        ThemeHelper.setTitleToAppCompatActivity(activity, getString(R.string.podcast_discover))
        if (previous != selection()) render()
    }

    override fun onDestroyView() {
        previous = null
        super.onDestroyView()
    }

    private fun selection() = ProfileManager.getActiveProfileId(requireContext()) to PodcastCountries.selected(requireContext())

    private fun render() {
        val root = (view as? ScrollView)?.getChildAt(0) as? LinearLayout ?: return
        loading?.cancel()
        opening?.cancel()
        root.removeAllViews()
        val selected = selection()
        previous = selected
        val context = root.context
        if (!PodcastCountries.allowed(context)) return
        root.addView(
            MaterialButton(context).apply {
                setText(R.string.podcast_countries)
                setOnClickListener { PodcastCountries.choose(context) { render() } }
            }
        )
        if (selected.second.isEmpty()) {
            root.addView(TextView(context).apply { setText(R.string.podcast_countries_summary) })
            return
        }
        root.addView(TextView(context).apply { setText(R.string.podcast_charts_source) })
        loading = viewLifecycleOwner.lifecycleScope.launch {
            val sections = listOf(false to PodcastHome.showChart, true to PodcastHome.episodeChart)
            for (country in selected.second) {
                for ((episodes, title) in sections) {
                    if (title == null) continue
                    val header = TextView(context).apply {
                        textSize = 20f
                        text = getString(R.string.podcast_chart_title, PodcastCountries.label(country), getString(title))
                        setPadding(0, root.paddingTop, 0, root.paddingTop / 2)
                    }
                    root.addView(header)
                    val loading = TextView(context).apply { setText(R.string.podcast_chart_loading) }
                    root.addView(loading)
                    val items = runInterruptible(Dispatchers.IO) {
                        runCatching { PodcastCharts.load(country, episodes) }.getOrDefault(emptyList())
                    }
                    if (selection() != selected) return@launch
                    root.removeView(loading)
                    if (items.isEmpty()) {
                        root.addView(
                            MaterialButton(context).apply {
                                setText(R.string.podcast_chart_retry)
                                setOnClickListener { render() }
                            }
                        )
                    }
                    items.forEachIndexed { index, item ->
                        root.addView(
                            MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                                text = getString(R.string.podcast_chart_entry, index + 1, item.title, item.artist)
                                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                                isAllCaps = false
                                setOnClickListener { open(this, item.link) }
                            }
                        )
                    }
                }
            }
        }
    }

    private fun open(button: MaterialButton, link: ApplePodcastLinks.Link) {
        if (opening?.isActive == true || previous != selection()) return
        button.isEnabled = false
        opening = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val target = runInterruptible(Dispatchers.IO) { runCatching { ApplePodcastLinks.resolve(link) }.getOrNull() }
                if (previous != selection() || !isResumed) return@launch
                if (target != null) {
                    ApplePodcastLinks.open(requireContext(), target)
                } else {
                    Toast.makeText(context, R.string.apple_podcast_unavailable, Toast.LENGTH_LONG).show()
                }
            } finally {
                button.isEnabled = true
            }
        }
    }
}
