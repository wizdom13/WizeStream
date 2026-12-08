/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download.artwork

import android.content.Context
import android.graphics.BitmapFactory
import androidx.preference.PreferenceManager
import java.io.ByteArrayOutputStream
import java.io.Serializable
import java.util.concurrent.TimeUnit
import okhttp3.Request
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.util.image.ExtractorImageCompat

class DownloadArtworkRequest @JvmOverloads constructor(
    val format: String,
    val imageUrls: ArrayList<String>,
    // Null retains the behavior of pending downloads saved before metadata-only finalization.
    val includeArtwork: Boolean? = null,
    val musicTags: LinkedHashMap<String, String>? = null
) : Serializable {
    @JvmField var completed = false
    var capturedSourceCover = false
    var sourceCover: AudioArtwork? = null

    @Transient @Volatile
    var activeCall: okhttp3.Call? = null

    fun cancelFetch() {
        activeCall?.cancel()
    }

    companion object {
        const val PREFERENCE = "download_embed_audio_artwork"
        private const val serialVersionUID = 1L
        private const val MAX_CANDIDATES = 6
        private val youtubeId = Regex("[A-Za-z0-9_-]{11}")

        @JvmStatic
        fun create(context: Context, kind: Char, filename: String?, info: StreamInfo): DownloadArtworkRequest? {
            if (kind != 'a') return null
            val format = filename.orEmpty().substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
            if (format != "mp3" && format != "m4a") return null
            val artwork = PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREFERENCE, false)
            val tags = if (format == "mp3") DirectMp3Tags.requested(info) else linkedMapOf()
            if (!artwork && tags.isEmpty()) return null
            // Do not fetch or retain cover candidates when artwork embedding is disabled.
            val images = if (artwork) {
                candidateUrls(info)
            } else {
                emptyList()
            }
            return DownloadArtworkRequest(format, ArrayList(images), artwork, tags.takeIf { it.isNotEmpty() })
        }

        internal fun candidateUrls(info: StreamInfo): List<String> {
            val advertised = ExtractorImageCompat.thumbnailImages(info)
                .sortedByDescending { image -> image.width.coerceAtLeast(0).toLong() * image.height.coerceAtLeast(0) }
                .map { it.url }.filter { it.startsWith("https://") || it.startsWith("http://") }.distinct()
            val id = info.id
            if (info.serviceId != ServiceList.YouTube.serviceId || id == null || !youtubeId.matches(id)) {
                return advertised.take(MAX_CANDIDATES)
            }
            // Preserve the first advertised fallback before probing a possibly unavailable maxres.
            // Use the normal DownloaderImpl client: its Invidious interceptor routes ytimg requests.
            val maxres = "https://i.ytimg.com/vi/$id/maxresdefault.jpg"
            return (advertised.take(1) + maxres + advertised.drop(1)).distinct().take(MAX_CANDIDATES)
        }
    }
}

internal object DownloadArtworkImages {
    private const val MAX_PIXELS = 40_000_000L

    fun dimensions(artwork: AudioArtwork): Pair<Int, Int>? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(artwork.bytes, 0, artwork.bytes.size, options)
        if (options.outMimeType != artwork.mimeType || options.outWidth <= 0 || options.outHeight <= 0 ||
            options.outWidth.toLong() * options.outHeight > MAX_PIXELS
        ) {
            return null
        }
        val sample = BitmapFactory.Options().apply { inSampleSize = (maxOf(options.outWidth, options.outHeight) / 128).coerceAtLeast(1) }
        val decoded = BitmapFactory.decodeByteArray(artwork.bytes, 0, artwork.bytes.size, sample) ?: return null
        decoded.recycle()
        return options.outWidth to options.outHeight
    }

    /** Compare advertised candidates at their actual resolution, preserving JPEG/PNG source bytes. */
    fun fetch(request: DownloadArtworkRequest, cancelled: () -> Boolean): AudioArtwork? {
        if (cancelled()) return null
        if (request.imageUrls.isEmpty()) {
            DownloadArtworkDiagnostics.report("no_thumbnail_candidates")
            return null
        }
        val client = runCatching { DownloaderImpl.getInstance().client.newBuilder().callTimeout(8, TimeUnit.SECONDS).build() }
            .onFailure { DownloadArtworkDiagnostics.report("http_client_unavailable", it) }.getOrNull() ?: return null
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(24)
        val stopped = { cancelled() || System.nanoTime() >= deadline }
        val selected = chooseBest(request.imageUrls, stopped) { url ->
            runCatching {
                if (stopped()) return@runCatching null
                val call = client.newCall(Request.Builder().url(url).header("User-Agent", DownloaderImpl.USER_AGENT).build())
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) return@runCatching null
                call.timeout().timeout(minOf(TimeUnit.SECONDS.toNanos(8), remaining), TimeUnit.NANOSECONDS)
                request.activeCall = call
                if (stopped()) call.cancel()
                call.execute().use response@{ response ->
                    if (!response.isSuccessful) {
                        DownloadArtworkDiagnostics.report("thumbnail_http_error", httpStatus = response.code)
                        return@response null
                    }
                    val body = response.body ?: run {
                        DownloadArtworkDiagnostics.report("thumbnail_body_missing")
                        return@response null
                    }
                    if (body.contentLength() > AudioArtwork.MAX_BYTES) {
                        DownloadArtworkDiagnostics.report("thumbnail_exceeds_byte_limit")
                        return@response null
                    }
                    val bytes = body.byteStream().use bytes@{ input ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            if (stopped()) return@bytes null
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (output.size() + count > AudioArtwork.MAX_BYTES) {
                                DownloadArtworkDiagnostics.report("thumbnail_exceeds_byte_limit")
                                return@bytes null
                            }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    } ?: return@response null
                    DownloadArtworkImageDecoder.decode(bytes, body.contentType()?.toString(), stopped)
                }
            }.onFailure {
                if (!cancelled()) DownloadArtworkDiagnostics.report("thumbnail_fetch_failed", it)
            }.also { request.activeCall = null }.getOrNull()
        }
        // Budget expiry may preserve a valid fallback, but explicit cancellation must not.
        if (cancelled()) return null
        if (System.nanoTime() >= deadline) DownloadArtworkDiagnostics.report("thumbnail_time_budget_exhausted")
        if (selected == null) DownloadArtworkDiagnostics.report("no_valid_thumbnail")
        return selected
    }

    internal fun chooseBest(urls: List<String>, cancelled: () -> Boolean, load: (String) -> AudioArtwork?): AudioArtwork? {
        var best: AudioArtwork? = null
        var bestPixels = 0L
        for (url in urls.take(6)) {
            if (cancelled()) break
            val image = runCatching { load(url) }.onFailure {
                if (!cancelled()) DownloadArtworkDiagnostics.report("thumbnail_candidate_failed", it)
            }.getOrNull() ?: continue
            if (cancelled()) break
            val dimensions = dimensions(image)
            if (dimensions == null) {
                DownloadArtworkDiagnostics.report("thumbnail_invalid_or_exceeds_pixel_limit")
                continue
            }
            val pixels = dimensions.first.toLong() * dimensions.second
            if (pixels > bestPixels) {
                best = image
                bestPixels = pixels
            }
        }
        return best
    }
}
