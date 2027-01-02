/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.podcasts

import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.services.rss.RssLinks
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper

internal object PodcastCreator {
    internal fun identity(country: String, feed: String, rows: List<PodcastCatalog.Show>): PodcastCatalog.Show? = rows.filter { it.country == country && it.feed == feed && it.artistId != null && it.artist.isNotBlank() }
        .distinctBy { it.artistId }.singleOrNull()

    internal fun others(current: PodcastCatalog.Show, rows: List<PodcastCatalog.Show>): List<PodcastCatalog.Show> {
        val id = current.artistId ?: return emptyList()
        return rows.filter { it.artistId == id && it.country == current.country && it.feed != current.feed && it.id != current.id }
            .distinctBy { it.feed }.take(50)
    }

    @JvmStatic
    fun bind(fragment: Fragment, label: TextView, info: ChannelInfo) {
        if (info.serviceId != ServiceList.Podcasts.serviceId) return
        val feed = runCatching { RssLinks.feedUrl(info.url) }.getOrNull() ?: return
        val context = label.context
        val owner = fragment.viewLifecycleOwner
        val profile = ProfileManager.getActiveProfileId(context)
        val markets = PodcastCountries.selected(context)
        val token = Any()
        label.setTag(R.id.podcast_creator_request, token)
        label.visibility = View.GONE
        if (markets.isEmpty()) return
        fun valid() = fragment.isAdded && label.getTag(R.id.podcast_creator_request) === token &&
            profile == ProfileManager.getActiveProfileId(context) && markets == PodcastCountries.selected(context)

        fun showCreator(show: PodcastCatalog.Show?, market: String) {
            label.isFocusable = true
            label.isEnabled = true
            label.visibility = View.VISIBLE
            label.text = if (show != null) context.getString(R.string.podcast_creator_more, show.artist) else context.getString(R.string.podcast_creator_find)
            fun load() {
                if (!valid()) return
                label.isEnabled = false
                owner.lifecycleScope.launch {
                    val result = runInterruptible(Dispatchers.IO) {
                        runCatching {
                            val current = show ?: search(market, info.name, feed) ?: return@runCatching null
                            val rows = PodcastCatalog.lookup(current.country, listOf(requireNotNull(current.artistId)))
                            current to others(current, rows.mapNotNull { PodcastCatalog.show(current.country, it) })
                        }
                    }
                    if (!valid()) return@launch
                    label.isEnabled = true
                    if (!fragment.isResumed) return@launch
                    val match = result.getOrNull()
                    if (match == null || match.second.isEmpty()) {
                        Toast.makeText(context, if (result.isFailure) R.string.podcast_creator_error else R.string.podcast_creator_empty, Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    val (creator, titles) = match
                    label.text = context.getString(R.string.podcast_creator_more, creator.artist)
                    MaterialAlertDialogBuilder(context)
                        .setTitle(context.getString(R.string.podcast_creator_catalog, creator.artist))
                        .setItems(titles.map { it.name }.toTypedArray()) { _, index ->
                            if (valid()) {
                                val item = titles[index]
                                NavigationHelper.openChannelFragment(fragment.parentFragmentManager, info.serviceId, RssLinks.channelUrl(item.feed), item.name)
                            }
                        }.setNegativeButton(R.string.cancel, null).show()
                }
            }
            label.setOnClickListener {
                if (!valid()) return@setOnClickListener
                if (show != null) {
                    load()
                } else {
                    MaterialAlertDialogBuilder(context)
                        .setMessage(context.getString(R.string.podcast_creator_ask, info.name.take(160), PodcastCountries.label(market)))
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.search) { _, _ -> load() }
                        .show()
                }
            }
        }

        owner.lifecycleScope.launch {
            for (market in markets) {
                if (!valid()) return@launch
                val match = identity(market, feed, PodcastDirectory.entries(market).map { it.show })
                if (!valid()) return@launch
                if (match != null) {
                    showCreator(match, market)
                    return@launch
                }
            }
            // A non-charting show might still be public. Only perform a title search by explicit request.
            if (info.name.isNotBlank() && !info.name.contains("://")) showCreator(null, markets.first())
        }
    }

    private fun search(market: String, title: String, feed: String): PodcastCatalog.Show? {
        val query = URLEncoder.encode(title.take(160), "UTF-8")
        val data = PodcastCatalog.request("https://itunes.apple.com/search?term=$query&country=$market&media=podcast&entity=podcast&limit=10")
        return identity(market, feed, PodcastCatalog.rows(data).mapNotNull { PodcastCatalog.show(market, it) })
    }
}
