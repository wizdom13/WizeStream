/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.example.fixture

import com.grack.nanojson.JsonObject
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.jsoup.nodes.Element
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.plugin.WizeStreamPlugin
import org.schabi.newpipe.extractor.plugin.WizeStreamPluginContext

class NativeFixturePlugin : WizeStreamPlugin {
    override fun createService(serviceId: Int, context: WizeStreamPluginContext): StreamingService = FixtureService(serviceId, "Native fixture", FixtureData.NATIVE_BASE)
}

/** Deliberately inherit getThumbnailUrl and the stream metadata defaults through API-23 D8. */
class FixtureStreamItem @JvmOverloads constructor(data: JsonObject = FixtureData.stream(true), base: String = FixtureData.NATIVE_BASE) : FixtureStreamData(data, base) {
    /** A host-created DOM element crosses the class-loader boundary unchanged. */
    constructor(element: Element) : this(FixtureData.stream(true).apply { put("name", element.attr("data-name")) }, FixtureData.NATIVE_BASE)

    override fun getThumbnails(): List<Image> = listOf(Image(data.getString("thumbnail"), -1, -1, Image.ResolutionLevel.MEDIUM))
}

class FixtureChannelItem @JvmOverloads constructor(data: JsonObject = FixtureData.channel(), base: String = FixtureData.NATIVE_BASE) : FixtureChannelData(data, base) {
    override fun getThumbnails(): List<Image> = listOf(Image(data.getString("thumbnail"), -1, -1, Image.ResolutionLevel.MEDIUM))
}

class FixturePlaylistItem @JvmOverloads constructor(data: JsonObject = FixtureData.playlist(), base: String = FixtureData.NATIVE_BASE) : FixturePlaylistData(data, base) {
    override fun getThumbnails(): List<Image> = listOf(Image(data.getString("thumbnail"), -1, -1, Image.ResolutionLevel.MEDIUM))
}

/** Exercise the actual host async request/callback ABI; tests complete this synchronously. */
internal object FixtureTransport {
    fun response(downloader: Downloader, url: String): Response {
        val completed = CountDownLatch(1)
        val response = AtomicReference<Response>()
        val failure = AtomicReference<Exception>()
        val call = downloader.getAsync(
            url,
            object : Downloader.AsyncCallback {
                override fun onSuccess(value: Response) {
                    response.set(value)
                    completed.countDown()
                }
                override fun onError(error: Exception) {
                    failure.set(error)
                    completed.countDown()
                }
            }
        )
        try {
            if (!completed.await(5, TimeUnit.SECONDS)) {
                call.cancel()
                throw IOException("The fixture downloader did not complete its callback")
            }
        } catch (error: InterruptedException) {
            call.cancel()
            throw error
        }
        failure.get()?.let { throw it }
        return response.get() ?: throw IOException("The fixture downloader returned no response")
    }
}
