/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.example.fixture

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import java.net.URI
import java.time.OffsetDateTime
import org.schabi.newpipe.extractor.channel.ChannelInfoItemExtractor
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItemExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItemExtractor
import org.schabi.newpipe.extractor.stream.StreamType

/** A plugin-owned serialized type which must be restored through the plugin class loader. */
enum class FixtureTab { LIVE, VIDEOS }

object FixtureData {
    const val NATIVE_BASE = "https://native.example.invalid"
    const val LEGACY_BASE = "https://legacy.example.invalid"

    fun page(downloader: Downloader, url: String): JsonObject = JsonParser.`object`().from(FixtureTransport.response(downloader, url).responseBody())

    fun url(base: String, value: String): String = URI(base).resolve(value).toString()

    fun date(value: String?): DateWrapper? = value?.let { DateWrapper(OffsetDateTime.parse(it)) }

    fun stream(native: Boolean): JsonObject = JsonObject().apply {
        put("name", if (native) "Native fixture lesson" else "Fixture live lesson")
        put("url", "/watch/lesson")
        put("thumbnail", if (native) "https://media.example.invalid/native-poster.jpg" else "https://media.example.invalid/live.png")
        put("uploader", if (native) "Fixture uploader" else "Fixture streamer")
        put("uploaderUrl", "/channel/fixture")
        put("duration", if (native) 125L else -1L)
        put("views", if (native) 1250L else 456L)
        put("streamType", if (native) "VIDEO_STREAM" else "LIVE_STREAM")
        put("uploadDate", if (native) "2025-01-02T03:04:05Z" else null)
    }

    fun channel(): JsonObject = JsonObject().apply {
        put("name", "Fixture channel")
        put("url", "/channel/fixture")
        put("thumbnail", "https://media.example.invalid/avatar.png")
        put("description", "Saved channel")
        put("subscribers", 123L)
        put("streamCount", -1L)
    }

    fun playlist(): JsonObject = JsonObject().apply {
        put("name", "Fixture category")
        put("url", "/playlist/fixture")
        put("thumbnail", "https://media.example.invalid/category.png")
        put("uploader", "Fixture streamer")
        put("streamCount", -1L)
    }
}

// These bases implement only required item metadata. The variant's concrete class chooses the
// old thumbnail-URL contract or the native image-list contract; all other defaults are inherited.
abstract class FixtureStreamData(protected val data: JsonObject, private val base: String) : StreamInfoItemExtractor {
    override fun getName(): String = data.getString("name")
    override fun getUrl(): String = FixtureData.url(base, data.getString("url"))
    override fun getStreamType(): StreamType = StreamType.valueOf(data.getString("streamType", "VIDEO_STREAM"))
    override fun getDuration(): Long = data.getLong("duration", -1L)
    override fun getViewCount(): Long = data.getLong("views", -1L)
    override fun getUploaderName(): String = data.getString("uploader", "Fixture uploader")
    override fun getUploaderUrl(): String = FixtureData.url(base, data.getString("uploaderUrl", "/channel/fixture"))
    override fun getTextualUploadDate(): String? = data.getString("uploadDate", null)
    override fun getUploadDate(): DateWrapper? = FixtureData.date(textualUploadDate)
}

abstract class FixtureChannelData(protected val data: JsonObject, private val base: String) : ChannelInfoItemExtractor {
    override fun getName(): String = data.getString("name")
    override fun getUrl(): String = FixtureData.url(base, data.getString("url"))
    override fun getDescription(): String = data.getString("description", "")
    override fun getSubscriberCount(): Long = data.getLong("subscribers", -1L)
    override fun getStreamCount(): Long = data.getLong("streamCount", -1L)
    override fun isVerified(): Boolean = false
}

abstract class FixturePlaylistData(protected val data: JsonObject, private val base: String) : PlaylistInfoItemExtractor {
    override fun getName(): String = data.getString("name")
    override fun getUrl(): String = FixtureData.url(base, data.getString("url"))
    override fun getUploaderName(): String = data.getString("uploader", "Fixture uploader")
    override fun getStreamCount(): Long = data.getLong("streamCount", -1L)
}
