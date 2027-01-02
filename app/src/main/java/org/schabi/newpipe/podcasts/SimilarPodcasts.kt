/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.podcasts

import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.button.MaterialButton
import java.util.Locale
import kotlinx.coroutines.launch
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.services.rss.RssLinks
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper

internal object SimilarPodcasts {
    internal fun matches(
        country: String,
        feed: String,
        categories: List<String>,
        entries: List<PodcastDirectory.Entry>
    ): List<PodcastCatalog.Show> {
        val local = entries.filter { it.show.country == country }
        val current = local.firstOrNull { it.show.feed == feed }?.show
        val tags = categories.map { it.lowercase(Locale.ROOT) }.toSet() - "podcasts"
        return local.filter { candidate ->
            candidate.show.feed != feed && candidate.show.id != current?.id &&
                (candidate.categories.any(tags::contains) || current != null && candidate.show.genres.any(current.genres::contains))
        }.map { it.show }.distinctBy { it.feed }.take(8)
    }

    @JvmStatic
    fun bind(fragment: Fragment, header: AppBarLayout, info: ChannelInfo) {
        header.findViewById<View>(R.id.similar_podcast_row)?.let(header::removeView)
        if (info.serviceId != ServiceList.Podcasts.serviceId) return
        val feed = runCatching { RssLinks.feedUrl(info.url) }.getOrNull() ?: return
        val context = header.context
        val profile = ProfileManager.getActiveProfileId(context)
        val countries = PodcastCountries.selected(context)
        if (countries.isEmpty()) return
        val group = LinearLayout(context).apply {
            id = R.id.similar_podcast_row
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val pad = (12 * context.resources.displayMetrics.density).toInt()
        val row = LinearLayout(context)
        group.addView(
            TextView(context).apply {
                setText(R.string.similar_podcasts)
                setPadding(pad, 0, pad, 0)
            }
        )
        group.addView(HorizontalScrollView(context).apply { addView(row) })
        header.addView(
            group,
            AppBarLayout.LayoutParams(-1, -2).apply { scrollFlags = AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL }
        )
        fun valid() = group.parent === header && profile == ProfileManager.getActiveProfileId(context) && countries == PodcastCountries.selected(context)
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            val seen = mutableSetOf<String>()
            for (country in countries) {
                if (!valid()) return@launch
                val matches = matches(country, feed, info.tags.orEmpty(), PodcastDirectory.entries(country))
                if (!valid()) return@launch
                for (show in matches) {
                    if (!seen.add(show.feed)) continue
                    row.addView(
                        MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                            text = context.getString(R.string.similar_podcast_entry, show.name, PodcastCountries.label(country))
                            isAllCaps = false
                            maxLines = 2
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            setOnClickListener {
                                if (valid()) {
                                    NavigationHelper.openChannelFragment(fragment.parentFragmentManager, info.serviceId, RssLinks.channelUrl(show.feed), show.name)
                                }
                            }
                        },
                        15 * pad,
                        -2
                    )
                    group.visibility = View.VISIBLE
                }
            }
        }
    }
}
