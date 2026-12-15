/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download.hls

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UriUtil
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import org.schabi.newpipe.extractor.MediaFormat

/** Export a completed SoundCloud media playlist exclusively from the mission's private cache. */
internal object HlsAudioExporter {
    fun export(context: Context, plan: HlsDownloadPlan, output: File, format: MediaFormat, cancelled: () -> Boolean) {
        if (format == MediaFormat.M4A) {
            HlsMp4Exporter.exportChecked(context, plan, output, true, cancelled)
            return
        }
        val mime = when (format) {
            MediaFormat.MP3 -> MimeTypes.AUDIO_MPEG
            MediaFormat.OPUS -> MimeTypes.AUDIO_OPUS
            else -> throw UnsupportedHlsDownloadException("Unsupported HLS audio format")
        }
        var complete = false
        try {
            copyPackedAudio(context, plan, output, cancelled)
            HlsMp4Exporter.validateOutput(plan, output, mime, cancelled)
            checkActive(cancelled)
            complete = true
        } finally {
            if (!complete) output.delete()
        }
    }

    // Packed audio is already encoded. Preserve byte ranges and verify the single
    // resulting track and its duration before the destination is opened.
    private fun copyPackedAudio(context: Context, plan: HlsDownloadPlan, output: File, cancelled: () -> Boolean) {
        checkActive(cancelled)
        val cache = HlsDownloadCache.open(context, plan.cacheId)
        try {
            val offline = HlsDownloadCache.offlineFactory(cache)
            val playlist = HlsDownloadPreparation.readPlaylist(offline, plan.manifestUrl, HlsPlaylistParser())
                as? HlsMediaPlaylist ?: throw IOException("Expected a cached audio playlist")
            HlsDownloadPreparation.validateMedia(playlist)
            if (playlist.durationUs != plan.durationUs) throw IOException("HLS audio playlist changed")
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            output.outputStream().buffered().use { sink ->
                fun append(segment: HlsMediaPlaylist.Segment) {
                    checkActive(cancelled)
                    val source = offline.createDataSource()
                    val spec = DataSpec.Builder()
                        .setUri(UriUtil.resolve(playlist.baseUri, segment.url))
                        .setPosition(segment.byteRangeOffset)
                        .setLength(segment.byteRangeLength)
                        .build()
                    val start = total
                    try {
                        val expected = source.open(spec)
                        while (true) {
                            checkActive(cancelled)
                            val count = source.read(buffer, 0, buffer.size)
                            if (count == C.RESULT_END_OF_INPUT) break
                            total += count
                            if (total > 32L * 1024 * 1024 * 1024) throw IOException("HLS audio exceeds download limit")
                            sink.write(buffer, 0, count)
                        }
                        if (total == start || (expected >= 0 && total - start != expected)) {
                            throw IOException("Incomplete cached audio segment")
                        }
                    } finally {
                        source.close()
                    }
                }
                playlist.segments.first().initializationSegment?.let { append(it) }
                playlist.segments.forEach { append(it) }
            }
        } finally {
            cache.release()
        }
    }

    private fun checkActive(cancelled: () -> Boolean) {
        if (Thread.currentThread().isInterrupted || cancelled()) throw InterruptedIOException("Audio export cancelled")
    }
}
