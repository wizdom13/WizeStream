/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.example.fixture

import com.grack.nanojson.JsonObject
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.plugin.PipePipePlugin
import org.schabi.newpipe.extractor.plugin.PluginContext

class LegacyFixturePlugin : PipePipePlugin {
    override fun createService(serviceId: Int, context: PluginContext): StreamingService = FixtureService(serviceId, "Legacy fixture", FixtureData.LEGACY_BASE)
}

/** Compiled against pinned legacy interfaces, which have no image-list/new host metadata API. */
class FixtureStreamItem @JvmOverloads constructor(data: JsonObject = FixtureData.stream(false), base: String = FixtureData.LEGACY_BASE) : FixtureStreamData(data, base) {
    override fun getThumbnailUrl(): String = data.getString("thumbnail")
}

class FixtureChannelItem @JvmOverloads constructor(data: JsonObject = FixtureData.channel(), base: String = FixtureData.LEGACY_BASE) : FixtureChannelData(data, base) {
    override fun getThumbnailUrl(): String = data.getString("thumbnail")
}

class FixturePlaylistItem @JvmOverloads constructor(data: JsonObject = FixtureData.playlist(), base: String = FixtureData.LEGACY_BASE) : FixturePlaylistData(data, base) {
    override fun getThumbnailUrl(): String = data.getString("thumbnail")
}

internal object FixtureTransport {
    fun response(downloader: Downloader, url: String): Response = downloader.get(url)
}
