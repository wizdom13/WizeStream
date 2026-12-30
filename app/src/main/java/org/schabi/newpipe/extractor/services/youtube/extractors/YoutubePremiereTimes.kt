/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import java.io.InterruptedIOException
import java.time.OffsetDateTime
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeStreamLinkHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/** Some Videos cards only carry the Upcoming badge. Limit extra metadata calls per extractor. */
internal class YoutubePremiereTimes {
    private val attempted = mutableSetOf<String>()

    fun fill(tab: String, items: List<InfoItem>, country: ContentCountry) {
        fillFrom(tab, items) { id ->
            val response = YoutubeParsingHelper.getWebPlayerResponseSync(id, country, null)
            JsonParser.`object`().from(YoutubeParsingHelper.getValidJsonResponseBody(response))
        }
    }

    fun fillFrom(tab: String, items: List<InfoItem>, lookup: (String) -> JsonObject) {
        if (tab != ChannelTabs.VIDEOS) return
        for (item in items) {
            if (attempted.size >= 2 || Thread.currentThread().isInterrupted) return
            if (item !is StreamInfoItem || item.streamType != StreamType.VIDEO_STREAM ||
                item.upcomingStatus != true || item.uploadDate != null
            ) {
                continue
            }
            try {
                val id = YoutubeStreamLinkHandlerFactory.getInstance().getId(item.url)
                if (!attempted.add(id)) continue
                val player = lookup(id)
                val details = player.getObject("videoDetails")
                if (details.getString("videoId") != id || details.getBoolean("isLive")) continue
                val live = player.getObject("microformat").getObject("playerMicroformatRenderer").getObject("liveBroadcastDetails")
                if (live.getBoolean("isLiveNow") || !live.getString("endTimestamp").isNullOrBlank()) continue
                val schedule = player.getObject("playabilityStatus").getObject("liveStreamability")
                    .getObject("liveStreamabilityRenderer").getObject("offlineSlate").getObject("liveStreamOfflineSlateRenderer")
                val time = YoutubeScheduledTime.epoch(schedule["scheduledStartTime"])
                    ?: live.getString("startTimestamp")?.let { OffsetDateTime.parse(it) } ?: continue
                item.uploadDate = DateWrapper(time)
                item.textualUploadDate = time.toString()
            } catch (_: InterruptedIOException) {
                return
            } catch (_: Exception) {
                // A missing schedule must never prevent browsing the channel.
            }
        }
    }
}
