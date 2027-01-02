/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.podcasts

import android.content.Context
import android.widget.Toast
import com.grack.nanojson.JsonObject
import java.net.URI
import java.util.Locale
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.rss.RssLinks
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.util.ExtractorHelper
import org.schabi.newpipe.util.NavigationHelper

internal object ApplePodcastLinks {
    data class Link(val country: String, val showId: Long, val episodeId: Long?)
    data class Target(val show: PodcastCatalog.Show, val episode: String?, val fallback: Boolean)

    private val path = Regex("/(?:([a-zA-Z]{2})/)?podcast/(?:[^/]+/)?id([0-9]+)/?")

    @JvmStatic
    fun parse(url: String): Link? = runCatching {
        val uri = URI(url)
        require(uri.scheme.equals("https", true) && uri.host.equals("podcasts.apple.com", true))
        require(uri.userInfo == null && uri.port == -1)
        val match = path.matchEntire(uri.rawPath) ?: return null
        val country = match.groupValues[1].uppercase(Locale.ROOT).ifEmpty { "US" }
        val episode = uri.rawQuery.orEmpty().split('&').filter { it.substringBefore('=') == "i" }
        require(episode.size <= 1)
        Link(country, match.groupValues[2].toLong().also { require(it > 0) }, episode.singleOrNull()?.substringAfter('=')?.toLong()?.also { require(it > 0) })
    }.getOrNull()

    internal fun match(link: Link, rows: List<JsonObject>): Target {
        val show = rows.firstNotNullOfOrNull { PodcastCatalog.show(link.country, it)?.takeIf { show -> show.id == link.showId } }
            ?: error("No public feed for this show")
        val id = link.episodeId ?: return Target(show, null, false)
        val row = rows.singleOrNull {
            it["kind"] == "podcast-episode" && it["collectionId"].toString() == show.id.toString() && it["trackId"].toString() == id.toString()
        }
        val guid = (row?.get("episodeGuid") as? String)?.trim()?.takeIf(String::isNotBlank)
        val url = guid?.let { runCatching { RssLinks.episodeUrl(show.feed, it) }.getOrNull() }
        return Target(show, url, url == null)
    }

    @JvmStatic
    fun resolve(link: Link): Target {
        val rows = PodcastCatalog.lookup(link.country, listOf(link.showId), link.episodeId != null)
        val target = match(link, rows)
        val episode = target.episode ?: return target
        // The Apple episode list may outlive the publisher's feed. Only open a matching RSS episode.
        return try {
            ExtractorHelper.getStreamInfo(ServiceList.Podcasts.serviceId, episode, false).blockingGet()
            target
        } catch (error: Exception) {
            if (Thread.currentThread().isInterrupted) throw error
            target.copy(episode = null, fallback = true)
        }
    }

    @JvmStatic
    fun open(context: Context, target: Target) {
        if (KidsMode.isEnabled(context)) return
        val service = ServiceList.Podcasts.serviceId
        if (target.fallback) Toast.makeText(context, R.string.apple_episode_missing, Toast.LENGTH_LONG).show()
        val intent = target.episode?.let { NavigationHelper.getStreamIntent(context, service, it, null) }
            ?: NavigationHelper.getChannelIntent(context, service, RssLinks.channelUrl(target.show.feed))
        context.startActivity(intent)
    }
}
