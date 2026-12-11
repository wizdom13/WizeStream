/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import java.util.UUID
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Detail
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Item
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Kind
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Media
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.MediaKind
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Operation
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Result

/** Retain provider continuation state only inside this one isolated service generation. */
internal class PluginSandboxExtractorForwarding(private val service: StreamingService) {
    private data class Cursor(val extractor: ListExtractor<out InfoItem>, val page: Page)

    private val cursors = linkedMapOf<String, Cursor>()

    fun extract(request: PluginSandboxExtractorWire.Request): Result = when (request.operation) {
        Operation.STREAM -> stream(request.value)

        Operation.DISCARD -> {
            cursors.remove(request.value)
            Result(emptyList())
        }

        Operation.NEXT -> {
            val cursor = requireNotNull(cursors.remove(request.value)) { "Continuation expired" }
            page(cursor.extractor, cursor.extractor.getPage(cursor.page))
        }

        else -> {
            val extractor: ListExtractor<out InfoItem> = when (request.operation) {
                Operation.SEARCH -> service.getSearchExtractor(request.value)
                Operation.CHANNEL -> service.getChannelExtractor(request.value)
                Operation.PLAYLIST -> service.getPlaylistExtractor(request.value)
                Operation.KIOSK -> service.kioskList.getExtractorById(request.value, null)
                else -> error("Unsupported operation")
            }
            extractor.fetchPage()
            page(extractor, extractor.initialPage)
        }
    }

    private fun page(extractor: ListExtractor<out InfoItem>, page: ListExtractor.InfoItemsPage<out InfoItem>): Result {
        // Never silently truncate a provider page and lose items before the next continuation.
        require(page.items.size <= PluginSandboxExtractorWire.MAX_ITEMS)
        val items = page.items.map(::item)
        val continuation = if (page.hasNextPage()) {
            require(cursors.size < MAX_CURSORS) { "Too many active continuations" }
            UUID.randomUUID().toString().also { cursors[it] = Cursor(extractor, page.nextPage) }
        } else {
            null
        }
        return Result(items, continuation)
    }

    private fun item(info: InfoItem): Item {
        require(info.serviceId == service.serviceId)
        val kind = when (info) {
            is StreamInfoItem -> Kind.STREAM
            is ChannelInfoItem -> Kind.CHANNEL
            is PlaylistInfoItem -> Kind.PLAYLIST
            else -> error("Unsupported extractor item")
        }
        return Item(
            kind,
            info.url,
            info.name,
            safeUrl(info.thumbnailUrl),
            when (info) {
                is StreamInfoItem -> info.uploaderName
                is PlaylistInfoItem -> info.uploaderName
                else -> null
            }?.clean(512),
            (info as? StreamInfoItem)?.streamType,
            (info as? StreamInfoItem)?.duration?.coerceAtLeast(-1) ?: -1,
            when (info) {
                is StreamInfoItem -> info.viewCount
                is ChannelInfoItem -> info.subscriberCount
                is PlaylistInfoItem -> info.streamCount
                else -> -1
            }.coerceAtLeast(-3),
            uploaderUrl = when (info) {
                is StreamInfoItem -> safeUrl(info.uploaderUrl)
                is PlaylistInfoItem -> safeUrl(info.uploaderUrl)
                else -> null
            },
            uploaderId = when (info) {
                is StreamInfoItem -> info.uploaderId
                is PlaylistInfoItem -> info.uploaderId
                is ChannelInfoItem -> info.uploaderId
                else -> null
            }?.clean(512),
            membershipRequired = (info as? StreamInfoItem)?.requiresMembership(),
            shortForm = (info as? StreamInfoItem)?.isShortFormContent,
            upcoming = (info as? StreamInfoItem)?.upcomingStatus,
            uploadMillis = (info as? StreamInfoItem)?.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli(),
            approximateDate = (info as? StreamInfoItem)?.uploadDate?.isApproximation == true
        )
    }

    private fun stream(url: String): Result {
        val info = StreamInfo.getInfo(service, url)
        require(info.serviceId == service.serviceId)
        val media = buildList {
            info.videoStreams.orEmpty().forEach {
                media(it, if (it.isVideoOnly) MediaKind.VIDEO_ONLY else MediaKind.VIDEO, it.resolution, it.bitrate)?.let(::add)
            }
            info.videoOnlyStreams.orEmpty().forEach {
                media(it, MediaKind.VIDEO_ONLY, it.resolution, it.bitrate)?.let(::add)
            }
            info.audioStreams.orEmpty().forEach {
                media(it, MediaKind.AUDIO, it.audioTrackName.orEmpty(), it.averageBitrate)?.let(::add)
            }
            info.subtitles.orEmpty().forEach {
                media(it, MediaKind.SUBTITLE, it.languageTag, -1)?.let(::add)
            }
        }.distinct()
        require(media.size <= PluginSandboxExtractorWire.MAX_STREAMS)
        val summary = Item(
            Kind.STREAM,
            info.url,
            info.name,
            safeUrl(info.thumbnailUrl),
            info.uploaderName?.clean(512),
            info.streamType,
            info.duration.coerceAtLeast(-1),
            info.viewCount.coerceAtLeast(-3),
            uploaderUrl = safeUrl(info.uploaderUrl),
            membershipRequired = info.requiresMembership(),
            shortForm = info.isShortFormContent,
            upcoming = info.upcomingStatus,
            uploadMillis = info.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli(),
            approximateDate = info.uploadDate?.isApproximation == true
        )
        return Result(
            info.relatedItems.orEmpty().filter { it.serviceId == service.serviceId }.take(PluginSandboxExtractorWire.MAX_ITEMS).map(::item),
            detail = Detail(
                info.id,
                summary,
                info.description?.content.orEmpty().take(8192),
                safeUrl(info.hlsUrl),
                safeUrl(info.dashMpdUrl),
                !info.manifestRequestHeaders.isNullOrEmpty(),
                media,
                tags = info.tags.orEmpty().asSequence().filter { it.isNotBlank() && it.length <= 160 && it.none(Char::isISOControl) }
                    .distinct().take(100).toList(),
                category = info.category?.clean(160)?.takeIf { it.isNotBlank() },
                contentLanguage = info.languageInfo?.toLanguageTag()?.takeIf { it != "und" && it.length <= 64 },
                privacy = info.privacy,
                ageLimit = info.ageLimit.takeIf { it in 0..150 }
            )
        )
    }

    private fun media(stream: Stream, kind: MediaKind, label: String, bitrate: Int): Media? {
        if (!stream.isUrl || stream.deliveryMethod !in setOf(DeliveryMethod.PROGRESSIVE_HTTP, DeliveryMethod.HLS, DeliveryMethod.DASH) ||
            stream.deliveryMethodInfo != null
        ) {
            return null
        }
        val url = safeUrl(stream.content) ?: return null
        return Media(kind, stream.id, url, stream.deliveryMethod, stream.format, label.clean(512), bitrate.coerceAtLeast(-1), !stream.requestHeaders.isNullOrEmpty())
    }

    private fun safeUrl(url: String?): String? = url?.takeIf(PluginSandboxExtractorWire::url)

    private fun String.clean(limit: Int): String = filterNot(Char::isISOControl).take(limit)

    fun close() = cursors.clear()

    private companion object {
        const val MAX_CURSORS = 16
    }
}
