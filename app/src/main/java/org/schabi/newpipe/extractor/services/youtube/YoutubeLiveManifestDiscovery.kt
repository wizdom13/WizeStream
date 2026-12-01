/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.extractor.services.youtube

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Consumer
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamKind
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.utils.JsonUtils

/** HLS being playable does not establish whether another anonymous client exposes live DVR. */
object YoutubeLiveManifestDiscovery {
    class Result(val response: JsonObject, val streamingData: JsonObject, val nonce: String)

    @JvmStatic
    fun discoverIfNeeded(
        selectedResponse: JsonObject,
        existingData: List<JsonObject?>,
        localization: Localization,
        country: ContentCountry,
        videoId: String,
        onError: Consumer<Throwable>
    ): Result? {
        if (!needsRequest(selectedResponse, existingData, !ServiceList.YouTube.tokens.isNullOrBlank())) return null
        return try {
            val nonce = YoutubeParsingHelper.generateContentPlaybackNonce()
            val response = fetch(localization, country, videoId, nonce)
            val status = response.getObject("playabilityStatus").getString("status")
            if (YoutubeStreamExtractor.isPlayerResponseNotValid(response, videoId) ||
                status != null && !status.equals("OK", true)
            ) {
                throw ParsingException("Optional live manifest response is not playable for this video")
            }
            val dash = response.getObject("streamingData").getString("dashManifestUrl", "")
            if (dash.isBlank()) return null
            // Only add the newly discovered DASH window. Do not replace the primary client's
            // already playable HLS, direct streams, metadata, or authentication policy.
            Result(response, JsonObject().apply { put("dashManifestUrl", dash) }, nonce)
        } catch (error: Exception) {
            onError.accept(ExtractionException("Skipping optional VISIONOS live manifest discovery", error))
            null
        }
    }

    internal fun needsRequest(response: JsonObject, existingData: List<JsonObject?>, hasTokens: Boolean): Boolean = !hasTokens && YoutubeStreamKind.resolve(response, false) == StreamType.LIVE_STREAM &&
        existingData.none { !it?.getString("dashManifestUrl", "").isNullOrBlank() }

    internal fun fetch(
        localization: Localization,
        country: ContentCountry,
        videoId: String,
        nonce: String,
        timeoutMs: Long = minOf(8_000L, ServiceList.YouTube.loadingTimeout.coerceAtLeast(1) * 1_000L),
        nowNanos: () -> Long = System::nanoTime
    ): JsonObject {
        val deadline = nowNanos() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        val headers = mapOf(
            "Content-Type" to listOf("application/json"),
            "User-Agent" to listOf(YoutubeParsingHelper.getVisionOsUserAgent(localization)),
            "X-Goog-Api-Format-Version" to listOf("2")
        )
        val visitorBody = JsonWriter.string(
            YoutubeParsingHelper.prepareJsonBuilder(localization, country, InnertubeClientRequestInfo.ofVisionOsClient(), null).done()
        ).encodeToByteArray()
        val visitorResponse = awaitJson(deadline, nowNanos) { callback ->
            NewPipe.getDownloader().postAsync(
                YoutubeParsingHelper.YOUTUBEI_V1_URL + "visitor_id?" + YoutubeParsingHelper.DISABLE_PRETTY_PRINT_PARAMETER,
                headers,
                visitorBody,
                localization,
                callback
            )
        }
        val visitor = visitorResponse.getObject("responseContext").getString("visitorData", "")
        if (visitor.isBlank()) throw ParsingException("Optional live manifest visitor data is missing")
        val playerBody = JsonWriter.string(
            YoutubeParsingHelper.prepareVisionOsJsonBuilder(localization, country, visitor)
                .value("videoId", videoId).value("cpn", nonce)
                .value("contentCheckOk", true).value("racyCheckOk", true).done()
        ).encodeToByteArray()
        return awaitJson(deadline, nowNanos) { callback ->
            YoutubeParsingHelper.getJsonVisionOsPostResponseAsync(
                "player",
                playerBody,
                localization,
                "&t=${YoutubeParsingHelper.generateTParameter()}&id=$videoId",
                callback
            )
        }
    }

    private fun awaitJson(deadline: Long, nowNanos: () -> Long, start: (Downloader.AsyncCallback) -> CancellableCall): JsonObject {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Live manifest discovery interrupted")
        if (nowNanos() >= deadline) throw SocketTimeoutException("Optional live manifest deadline reached")
        val response = AtomicReference<Response>()
        val failure = AtomicReference<Exception>()
        val call = start(object : Downloader.AsyncCallback {
            override fun onSuccess(result: Response) {
                response.set(result)
            }

            override fun onError(error: Exception) {
                failure.set(error)
            }
        })
        try {
            if (!call.await((deadline - nowNanos()).coerceAtLeast(0), TimeUnit.NANOSECONDS) || nowNanos() >= deadline) {
                throw SocketTimeoutException("Optional live manifest deadline reached")
            }
            failure.get()?.let { throw it }
            val result = response.get() ?: throw ParsingException("Optional live manifest response is missing")
            return JsonUtils.toJsonObject(YoutubeParsingHelper.getValidJsonResponseBody(result))
        } catch (error: InterruptedException) {
            call.cancel()
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Live manifest discovery interrupted").apply { initCause(error) }
        } catch (error: Exception) {
            call.cancel()
            throw error
        }
    }
}
