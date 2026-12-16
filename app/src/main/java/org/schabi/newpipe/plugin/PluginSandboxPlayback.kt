/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import java.io.IOException
import java.io.OutputStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Detail
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Media
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.MediaKind

/** Create actual Media3 sources only using a session-owned, authorization-checked data source. */
internal class PluginSandboxPlayback(
    private val factory: DataSource.Factory,
    private val allows: (String) -> Boolean
) {
    fun source(media: Media): MediaSource {
        if (media.kind == MediaKind.SUBTITLE || media.requiresHeaders) {
            throw IOException("Plugin media requires an unsupported request contract")
        }
        return source(media.url, media.delivery)
    }

    /** Stream only a complete progressive audio/video track through the broker.
     * The caller owns staging, rollback, and publishing the destination after success.
     * Never return the media URI to the ordinary downloader.
     */
    fun copyProgressive(media: Media, output: OutputStream, limit: Long, isCurrent: () -> Boolean): Long {
        require(media.kind == MediaKind.VIDEO || media.kind == MediaKind.AUDIO)
        require(!media.requiresHeaders && media.delivery == DeliveryMethod.PROGRESSIVE_HTTP)
        require(limit > 0)
        requireAllowed(media.url)
        fun checkCurrent() {
            if (!isCurrent() || Thread.currentThread().isInterrupted) throw IOException("Plugin media session retired")
        }
        checkCurrent()
        val source = factory.createDataSource()
        try {
            val length = source.open(DataSpec(Uri.parse(media.url)))
            checkCurrent()
            if (length != C.LENGTH_UNSET.toLong() && length !in 1..limit) throw IOException("Plugin media exceeds download budget")
            val buffer = ByteArray(32 * 1024)
            var copied = 0L
            while (true) {
                checkCurrent()
                val count = source.read(buffer, 0, buffer.size)
                checkCurrent()
                if (count == C.RESULT_END_OF_INPUT) break
                if (count <= 0 || count > limit - copied) throw IOException("Invalid or oversized plugin media")
                output.write(buffer, 0, count)
                copied += count
            }
            if (copied == 0L || length != C.LENGTH_UNSET.toLong() && copied != length) {
                throw IOException("Incomplete plugin media transfer")
            }
            checkCurrent()
            return copied
        } finally {
            source.close()
        }
    }

    fun live(detail: Detail, preferHls: Boolean): MediaSource {
        if (detail.manifestRequiresHeaders) throw IOException("Plugin manifest requires unsupported headers")
        val hls = detail.hls
        val dash = detail.dash
        return when {
            hls != null && (preferHls || dash == null) -> source(hls, DeliveryMethod.HLS)
            dash != null -> source(dash, DeliveryMethod.DASH)
            else -> throw IOException("Plugin has no supported manifest")
        }
    }

    fun subtitle(media: Media): MediaSource {
        if (media.kind != MediaKind.SUBTITLE || media.requiresHeaders ||
            media.delivery != DeliveryMethod.PROGRESSIVE_HTTP
        ) {
            throw IOException("Unsupported plugin subtitle contract")
        }
        requireAllowed(media.url)
        val mime = media.format?.mimeType ?: throw IOException("Unknown plugin subtitle format")
        val configuration = MediaItem.SubtitleConfiguration.Builder(Uri.parse(media.url))
            .setMimeType(mime)
            .setLanguage(media.label)
            .build()
        return SingleSampleMediaSource.Factory(factory).createMediaSource(configuration, androidx.media3.common.C.TIME_UNSET)
    }

    private fun source(url: String, delivery: DeliveryMethod): MediaSource {
        requireAllowed(url)
        val item = MediaItem.fromUri(Uri.parse(url))
        return when (delivery) {
            DeliveryMethod.PROGRESSIVE_HTTP -> ProgressiveMediaSource.Factory(factory).createMediaSource(item)
            DeliveryMethod.HLS -> HlsMediaSource.Factory(factory).createMediaSource(item)
            DeliveryMethod.DASH -> DashMediaSource.Factory(factory).createMediaSource(item)
            else -> throw IOException("Unsupported plugin media delivery")
        }
    }

    private fun requireAllowed(url: String) {
        if (!PluginSandboxExtractorWire.url(url) || !allows(url)) throw IOException("Plugin media origin not approved")
    }
}
