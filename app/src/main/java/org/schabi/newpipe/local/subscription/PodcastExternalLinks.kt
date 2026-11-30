/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.content.Context
import org.schabi.newpipe.extractor.services.rss.RssLinks
import org.schabi.newpipe.profiles.ProfileManager

/** Internal episode identities stay in queues/history; external actions use the publisher's URL. */
object PodcastExternalLinks {
    @JvmStatic
    fun resolve(context: Context, value: String?): String? {
        if (value == null || !value.startsWith(RssLinks.BASE_URL + "/")) return value
        if (RssLinks.isChannelUrl(value)) return RssLinks.feedUrl(value)
        if (!RssLinks.isEpisodeUrl(value)) return value
        val target = RssLinks.episodeTarget(value)
        val snapshot = runCatching {
            PodcastEpisodeStorage.files(context).capture(ProfileManager.getActiveProfileId(context))
                .load(target.feedUrl, target.episodeId)
        }.getOrNull()
        return snapshot?.episode?.linkUrl ?: snapshot?.episode?.enclosures?.firstOrNull()?.url ?: target.feedUrl
    }
}
