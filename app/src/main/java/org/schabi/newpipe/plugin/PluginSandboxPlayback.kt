/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import java.io.IOException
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
