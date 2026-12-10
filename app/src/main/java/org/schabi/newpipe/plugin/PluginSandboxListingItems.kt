/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import java.time.Instant
import java.time.ZoneOffset
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * Create host-owned listing items with the registered host service identity. No thumbnail or
 * media URL is passed into the ordinary image/player pipelines: those need a session broker.
 * Navigation must still use the isolated extractor; content policy is applied by the host.
 */
internal object PluginSandboxListingItems {
    fun detach(serviceId: Int, item: PluginSandboxExtractorWire.Item): InfoItem {
        require(serviceId >= 0 && PluginSandboxExtractorWire.url(item.url))
        return when (item.kind) {
            PluginSandboxExtractorWire.Kind.STREAM -> StreamInfoItem(
                serviceId,
                item.url,
                item.title,
                requireNotNull(item.streamType)
            ).apply {
                setUploaderName(item.uploader)
                setUploaderUrl(item.uploaderUrl)
                setUploaderId(item.uploaderId)
                setDuration(item.duration)
                setViewCount(item.count)
                setRequiresMembership(requireNotNull(item.membershipRequired))
                setShortFormContent(requireNotNull(item.shortForm))
                setUpcomingStatus(item.upcoming)
                item.uploadMillis?.let { millis ->
                    setUploadDate(DateWrapper(Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC), item.approximateDate))
                }
            }

            PluginSandboxExtractorWire.Kind.CHANNEL -> ChannelInfoItem(serviceId, item.url, item.title).apply {
                setUploaderId(item.uploaderId)
                setSubscriberCount(item.count)
            }

            PluginSandboxExtractorWire.Kind.PLAYLIST -> PlaylistInfoItem(serviceId, item.url, item.title).apply {
                setUploaderName(item.uploader)
                setUploaderUrl(item.uploaderUrl)
                setUploaderId(item.uploaderId)
                setStreamCount(item.count)
            }
        }
    }
}
