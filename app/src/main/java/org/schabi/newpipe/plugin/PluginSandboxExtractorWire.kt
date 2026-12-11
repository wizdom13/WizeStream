/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.os.IBinder
import android.os.Parcel
import java.net.URI
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamType

/**
 * Bounded, typed extractor results. These are data only: receiving a URL does not authorize
 * fetching it, and neither plugin classes nor opaque provider Page objects cross the boundary.
 */
internal object PluginSandboxExtractorWire {
    const val TRANSACT_EXTRACT = IBinder.FIRST_CALL_TRANSACTION + 4
    private const val DESCRIPTOR = "org.schabi.newpipe.plugin.sandbox.extractor.v2"
    private const val VERSION = 2
    private const val MAX_FRAME = 256 * 1024
    internal const val MAX_ITEMS = 64
    internal const val MAX_STREAMS = 32
    private const val MAX_URL = 8192
    private const val MAX_TITLE = 512
    private const val MAX_DETAIL = 8192

    enum class Operation { SEARCH, CHANNEL, PLAYLIST, KIOSK, STREAM, NEXT, DISCARD }
    enum class Kind { STREAM, CHANNEL, PLAYLIST }
    enum class MediaKind { VIDEO, VIDEO_ONLY, AUDIO, SUBTITLE }

    data class Request(val generation: Long, val id: Long, val operation: Operation, val value: String)
    data class Item(
        val kind: Kind,
        val url: String,
        val title: String,
        val thumbnail: String?,
        val uploader: String?,
        val streamType: StreamType?,
        val duration: Long,
        val count: Long,
        val uploaderUrl: String? = null,
        val uploaderId: String? = null,
        val membershipRequired: Boolean? = null,
        val shortForm: Boolean? = null,
        val upcoming: Boolean? = null,
        val uploadMillis: Long? = null,
        val approximateDate: Boolean = false
    )

    data class Media(
        val kind: MediaKind,
        val id: String,
        val url: String,
        val delivery: DeliveryMethod,
        val format: MediaFormat?,
        val label: String,
        val bitrate: Int,
        val requiresHeaders: Boolean
    )

    data class Detail(
        val id: String,
        val item: Item,
        val description: String,
        val hls: String?,
        val dash: String?,
        val manifestRequiresHeaders: Boolean,
        val media: List<Media>,
        val tags: List<String> = emptyList(),
        val category: String? = null,
        val contentLanguage: String? = null,
        val privacy: StreamExtractor.Privacy? = null,
        val ageLimit: Int? = null
    )

    data class Result(
        val items: List<Item>,
        val continuation: String? = null,
        val detail: Detail? = null
    )

    fun writeRequest(parcel: Parcel, request: Request) {
        validate(request)
        parcel.writeInterfaceToken(DESCRIPTOR)
        parcel.writeInt(VERSION)
        parcel.writeLong(request.generation)
        parcel.writeLong(request.id)
        parcel.writeString(request.operation.name)
        parcel.writeString(request.value)
        frame(parcel)
    }

    fun readRequest(parcel: Parcel): Request {
        frame(parcel)
        parcel.enforceInterface(DESCRIPTOR)
        require(parcel.readInt() == VERSION)
        val request = Request(
            parcel.readLong(),
            parcel.readLong(),
            Operation.valueOf(requireNotNull(parcel.readString())),
            requireNotNull(parcel.readString())
        )
        require(parcel.dataAvail() == 0)
        validate(request)
        return request
    }

    fun writeResult(parcel: Parcel, request: Request, result: Result) {
        require(result.items.size <= MAX_ITEMS)
        require((request.operation == Operation.STREAM) == (result.detail != null))
        if (request.operation == Operation.DISCARD) require(result.items.isEmpty() && result.continuation == null)
        parcel.writeInt(VERSION)
        parcel.writeLong(request.generation)
        parcel.writeLong(request.id)
        parcel.writeString(request.operation.name)
        parcel.writeInt(result.items.size)
        result.items.forEach { writeItem(parcel, it) }
        parcel.writeString(result.continuation?.also(::token))
        parcel.writeInt(if (result.detail == null) 0 else 1)
        result.detail?.let { writeDetail(parcel, it) }
        frame(parcel)
    }

    fun readResult(parcel: Parcel, request: Request): Result {
        frame(parcel)
        require(parcel.readInt() == VERSION)
        require(parcel.readLong() == request.generation && parcel.readLong() == request.id)
        require(parcel.readString() == request.operation.name)
        val count = parcel.readInt()
        require(count in 0..MAX_ITEMS)
        val items = List(count) { readItem(parcel) }
        val continuation = parcel.readString()?.also(::token)
        val detail = if (readFlag(parcel)) readDetail(parcel) else null
        require((request.operation == Operation.STREAM) == (detail != null))
        if (detail != null) require(continuation == null)
        if (request.operation == Operation.DISCARD) require(items.isEmpty() && continuation == null)
        require(parcel.dataAvail() == 0)
        return Result(items, continuation, detail)
    }

    private fun writeItem(parcel: Parcel, item: Item) {
        validate(item)
        parcel.writeString(item.kind.name)
        parcel.writeString(item.url)
        parcel.writeString(item.title)
        parcel.writeString(item.thumbnail)
        parcel.writeString(item.uploader)
        parcel.writeString(item.streamType?.name)
        parcel.writeLong(item.duration)
        parcel.writeLong(item.count)
        parcel.writeString(item.uploaderUrl)
        parcel.writeString(item.uploaderId)
        writeNullableFlag(parcel, item.membershipRequired)
        writeNullableFlag(parcel, item.shortForm)
        writeNullableFlag(parcel, item.upcoming)
        parcel.writeInt(if (item.uploadMillis == null) 0 else 1)
        item.uploadMillis?.let(parcel::writeLong)
        parcel.writeInt(if (item.approximateDate) 1 else 0)
    }

    private fun readItem(parcel: Parcel): Item = Item(
        Kind.valueOf(requireNotNull(parcel.readString())),
        requireNotNull(parcel.readString()),
        requireNotNull(parcel.readString()),
        parcel.readString(),
        parcel.readString(),
        parcel.readString()?.let(StreamType::valueOf),
        parcel.readLong(),
        parcel.readLong(),
        parcel.readString(),
        parcel.readString(),
        readNullableFlag(parcel),
        readNullableFlag(parcel),
        readNullableFlag(parcel),
        if (readFlag(parcel)) parcel.readLong() else null,
        readFlag(parcel)
    ).also(::validate)

    private fun writeDetail(parcel: Parcel, detail: Detail) {
        validate(detail)
        parcel.writeString(detail.id)
        writeItem(parcel, detail.item)
        parcel.writeString(detail.description)
        parcel.writeString(detail.hls)
        parcel.writeString(detail.dash)
        parcel.writeInt(if (detail.manifestRequiresHeaders) 1 else 0)
        parcel.writeInt(detail.media.size)
        detail.media.forEach { media ->
            parcel.writeString(media.kind.name)
            parcel.writeString(media.id)
            parcel.writeString(media.url)
            parcel.writeString(media.delivery.name)
            // MediaFormat exposes a display-name field; the wire needs the enum identifier.
            parcel.writeString(media.format?.let { (it as Enum<*>).name })
            parcel.writeString(media.label)
            parcel.writeInt(media.bitrate)
            parcel.writeInt(if (media.requiresHeaders) 1 else 0)
        }
        parcel.writeInt(detail.tags.size)
        detail.tags.forEach(parcel::writeString)
        parcel.writeString(detail.category)
        parcel.writeString(detail.contentLanguage)
        parcel.writeString(detail.privacy?.name)
        parcel.writeInt(detail.ageLimit ?: -1)
    }

    private fun readDetail(parcel: Parcel): Detail {
        val id = requireNotNull(parcel.readString())
        val item = readItem(parcel)
        val description = requireNotNull(parcel.readString())
        val hls = parcel.readString()
        val dash = parcel.readString()
        val requiresHeaders = readFlag(parcel)
        val count = parcel.readInt()
        require(count in 0..MAX_STREAMS)
        val media = List(count) {
            Media(
                MediaKind.valueOf(requireNotNull(parcel.readString())),
                requireNotNull(parcel.readString()),
                requireNotNull(parcel.readString()),
                DeliveryMethod.valueOf(requireNotNull(parcel.readString())),
                parcel.readString()?.let(MediaFormat::valueOf),
                requireNotNull(parcel.readString()),
                parcel.readInt(),
                readFlag(parcel)
            )
        }
        val tagCount = parcel.readInt()
        require(tagCount in 0..100)
        val tags = List(tagCount) { requireNotNull(parcel.readString()) }
        val category = parcel.readString()
        val language = parcel.readString()
        val privacy = parcel.readString()?.let(StreamExtractor.Privacy::valueOf)
        val age = parcel.readInt()
        require(age >= -1)
        return Detail(
            id,
            item,
            description,
            hls,
            dash,
            requiresHeaders,
            media,
            tags,
            category,
            language,
            privacy,
            age.takeIf { it >= 0 }
        ).also(::validate)
    }

    private fun validate(request: Request) {
        require(request.generation > 0 && request.id > 0)
        when (request.operation) {
            Operation.SEARCH, Operation.KIOSK -> require(text(request.value, MAX_TITLE) && request.value.isNotBlank())
            Operation.NEXT, Operation.DISCARD -> token(request.value)
            else -> require(url(request.value))
        }
    }

    private fun validate(item: Item) {
        require(url(item.url) && text(item.title, MAX_TITLE) && item.title.isNotBlank())
        require(item.thumbnail == null || url(item.thumbnail))
        require(item.uploader == null || text(item.uploader, MAX_TITLE))
        require((item.kind == Kind.STREAM) == (item.streamType != null))
        require(item.duration in -1..Long.MAX_VALUE / 1000 && item.count >= -3)
        require(item.uploaderUrl == null || url(item.uploaderUrl))
        require(item.uploaderId == null || text(item.uploaderId, MAX_TITLE))
        require(!item.approximateDate || item.uploadMillis != null)
        require(
            item.kind == Kind.STREAM || item.membershipRequired == null && item.shortForm == null &&
                item.upcoming == null && item.uploadMillis == null
        )
    }

    private fun validate(detail: Detail) {
        require(detail.item.kind == Kind.STREAM)
        require(text(detail.id, MAX_TITLE) && detail.id.isNotBlank())
        require(detail.description.length <= MAX_DETAIL)
        require(detail.hls == null || url(detail.hls))
        require(detail.dash == null || url(detail.dash))
        require(detail.media.size <= MAX_STREAMS)
        require(detail.tags.size <= 100 && detail.tags.all { text(it, 160) && it.isNotBlank() })
        require(detail.category == null || text(detail.category, 160))
        require(detail.contentLanguage == null || text(detail.contentLanguage, 64))
        require(detail.ageLimit == null || detail.ageLimit in 0..150)
        detail.media.forEach {
            require(text(it.id, MAX_TITLE) && it.id.isNotBlank() && url(it.url) && text(it.label, MAX_TITLE))
            require(it.delivery in setOf(DeliveryMethod.PROGRESSIVE_HTTP, DeliveryMethod.HLS, DeliveryMethod.DASH))
            require(it.bitrate >= -1)
        }
    }

    private fun writeNullableFlag(parcel: Parcel, value: Boolean?) {
        val encoded = when (value) {
            null -> -1
            false -> 0
            true -> 1
        }
        parcel.writeInt(encoded)
    }

    private fun readNullableFlag(parcel: Parcel): Boolean? = when (parcel.readInt()) {
        -1 -> null
        0 -> false
        1 -> true
        else -> error("Invalid optional boolean field")
    }

    private fun readFlag(parcel: Parcel): Boolean = when (parcel.readInt()) {
        0 -> false
        1 -> true
        else -> error("Invalid boolean field")
    }

    private fun token(value: String) {
        require(value.length == 36 && runCatching { java.util.UUID.fromString(value).toString() == value }.getOrDefault(false))
    }

    private fun text(value: String, limit: Int): Boolean = value.length <= limit && value.none(Char::isISOControl)

    internal fun url(value: String): Boolean = text(value, MAX_URL) && runCatching {
        val uri = URI(value)
        uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443)
    }.getOrDefault(false)

    private fun frame(parcel: Parcel) {
        require(parcel.dataSize() in 1..MAX_FRAME && !parcel.hasFileDescriptors())
    }
}
