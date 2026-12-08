/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.schabi.newpipe.local.media.chapters.EmbeddedChapterReader
import org.schabi.newpipe.player.playqueue.PlayQueueItem

internal data class LocalMediaTechnicalMetadata(
    val width: Int = 0,
    val height: Int = 0,
    val rotation: Int = 0,
    val capturedAtMillis: Long = 0,
    val audioSampleRate: Int = 0,
    val audioChannelCount: Int = 0,
    val audioBitrate: Int = 0,
    val audioCodec: String = "",
    val audioBitDepth: Int = 0,
    val videoCodec: String = "",
    val videoBitrate: Int = 0,
    val videoBitDepth: Int = 0,
    val frameRate: Float = 0f,
    val dynamicRange: String = "",
    val colorStandard: String = "",
    val artist: String = "",
    val album: String = "",
    val genre: String = "",
    val subtitleTracks: List<LocalSubtitleTrack> = emptyList(),
    val trackNumber: String = "",
    val discNumber: String = "",
    val compilation: String = ""
)

internal object LocalMediaMetadataReader {
    fun read(context: Context, item: PlayQueueItem): LocalMediaTechnicalMetadata {
        val uri = Uri.parse(item.url)
        val retrieverMetadata = readRetrieverMetadata(context, uri)
        val tracks = readTrackMetadata(context, uri)
        return retrieverMetadata.copy(
            capturedAtMillis = readCapturedAtMillis(context, uri)
                .takeIf { it > 0 } ?: retrieverMetadata.capturedAtMillis,
            width = retrieverMetadata.width.takeIf { it > 0 } ?: tracks.width,
            height = retrieverMetadata.height.takeIf { it > 0 } ?: tracks.height,
            audioSampleRate = tracks.audioSampleRate,
            audioChannelCount = tracks.audioChannelCount,
            audioBitrate = tracks.audioBitrate,
            audioCodec = tracks.audioCodec,
            audioBitDepth = tracks.audioBitDepth,
            videoCodec = tracks.videoCodec,
            videoBitrate = tracks.videoBitrate,
            videoBitDepth = tracks.videoBitDepth,
            frameRate = tracks.frameRate,
            dynamicRange = tracks.dynamicRange,
            colorStandard = tracks.colorStandard,
            // Android's MediaExtractor can omit Matroska text/bitmap tracks. Do not
            // load subtitle payloads or make assumptions about playback support.
            subtitleTracks = tracks.subtitleTracks.ifEmpty {
                EmbeddedChapterReader.readMatroskaSubtitleTracks(context, uri).map { track ->
                    LocalSubtitleTrack(track.language, track.mimeType, forced = track.forced, default = track.default)
                }
            }
        )
    }

    // Library indexing does not read artwork or retain subtitle tracks.
    fun readForFacet(context: Context, uri: Uri, codecs: Boolean): LocalMediaTechnicalMetadata = if (codecs) {
        readTrackMetadata(context, uri).copy(subtitleTracks = emptyList())
    } else {
        readRetrieverMetadata(context, uri)
    }

    private fun readRetrieverMetadata(
        context: Context,
        uri: Uri
    ): LocalMediaTechnicalMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            LocalMediaTechnicalMetadata(
                width = retriever.intMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH),
                height = retriever.intMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT),
                rotation = retriever.intMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
                ),
                capturedAtMillis = parseMetadataDate(
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
                ),
                artist = retriever.textMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = retriever.textMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                genre = retriever.textMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE),
                trackNumber = retriever.textMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER),
                discNumber = retriever.textMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER),
                compilation = retriever.textMetadata(MediaMetadataRetriever.METADATA_KEY_COMPILATION)
            )
        } catch (_: Exception) {
            LocalMediaTechnicalMetadata()
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun readTrackMetadata(context: Context, uri: Uri): LocalMediaTechnicalMetadata {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            val formats = (0 until minOf(extractor.trackCount, 128)).mapNotNull { index ->
                runCatching { extractor.getTrackFormat(index) }.getOrNull()
            }
            fromTracks(formats)
        } catch (_: Exception) {
            LocalMediaTechnicalMetadata()
        } finally {
            runCatching { extractor.release() }
        }
    }

    internal fun fromTracks(formats: List<MediaFormat>): LocalMediaTechnicalMetadata {
        val audio = formats.firstOrNull { it.textValue(MediaFormat.KEY_MIME).startsWith("audio/") }
        val video = formats.firstOrNull { it.textValue(MediaFormat.KEY_MIME).startsWith("video/") }
        val audioMime = audio?.textValue(MediaFormat.KEY_MIME).orEmpty()
        val videoMime = video?.textValue(MediaFormat.KEY_MIME).orEmpty()
        val transfer = video?.intValue("color-transfer") ?: 0
        val hdr = when {
            videoMime == "video/dolby-vision" -> "Dolby Vision"

            // MediaFormat.COLOR_TRANSFER_ST2084 (6) and HLG (7). PQ alone does not prove HDR10.
            transfer == 6 -> "PQ (HDR)"

            transfer == 7 -> "HLG (HDR)"

            else -> ""
        }
        val color = when (video?.intValue("color-standard")) {
            1 -> "BT.709"
            2 -> "BT.601 (PAL)"
            4 -> "BT.601 (NTSC)"
            6 -> "BT.2020"
            else -> ""
        }
        return LocalMediaTechnicalMetadata(
            width = video?.intValue(MediaFormat.KEY_WIDTH) ?: 0,
            height = video?.intValue(MediaFormat.KEY_HEIGHT) ?: 0,
            audioSampleRate = audio?.intValue(MediaFormat.KEY_SAMPLE_RATE) ?: 0,
            audioChannelCount = audio?.intValue(MediaFormat.KEY_CHANNEL_COUNT) ?: 0,
            audioBitrate = audio?.intValue(MediaFormat.KEY_BIT_RATE) ?: 0,
            audioCodec = audioMime,
            audioBitDepth = audio?.intValue("bits-per-sample")?.takeIf { it in 1..64 } ?: 0,
            videoCodec = videoMime,
            videoBitrate = video?.intValue(MediaFormat.KEY_BIT_RATE) ?: 0,
            videoBitDepth = video?.intValue("bit-depth")?.takeIf { it in 1..32 } ?: 0,
            frameRate = video?.floatValue(MediaFormat.KEY_FRAME_RATE) ?: 0f,
            dynamicRange = hdr,
            colorStandard = color,
            subtitleTracks = LocalSubtitleMetadata.embedded(formats)
        )
    }

    private fun readCapturedAtMillis(context: Context, uri: Uri): Long = try {
        context.contentResolver.query(
            uri,
            arrayOf(DATE_TAKEN_COLUMN),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        } ?: 0L
    } catch (_: Exception) {
        0L
    }

    private fun MediaMetadataRetriever.intMetadata(key: Int): Int = extractMetadata(key)
        ?.toIntOrNull() ?: 0

    private fun MediaMetadataRetriever.textMetadata(key: Int): String = runCatching {
        extractMetadata(key).orEmpty().take(4096).trim()
    }.getOrDefault("")

    private fun MediaFormat.intValue(key: String): Int = runCatching {
        getInteger(key).coerceAtLeast(0)
    }.getOrDefault(0)

    private fun MediaFormat.floatValue(key: String): Float = (
        runCatching { getFloat(key) }.getOrNull() ?: intValue(key).toFloat()
        ).takeIf { it.isFinite() && it in 0f..1000f } ?: 0f

    private fun MediaFormat.textValue(key: String): String = runCatching {
        getString(key).orEmpty().take(128).trim()
    }.getOrDefault("")

    private fun parseMetadataDate(value: String?): Long {
        val compactDate = value?.take(8)?.takeIf { date -> date.all(Char::isDigit) }
            ?: return 0L
        return try {
            LocalDate.parse(compactDate, DateTimeFormatter.BASIC_ISO_DATE)
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        } catch (_: Exception) {
            0L
        }
    }

    private const val DATE_TAKEN_COLUMN = "datetaken"
}

internal object LocalMediaMetadataFormatter {
    fun format(mimeType: String?): String = when (mimeType?.lowercase(Locale.ROOT)) {
        "video/mp4" -> "MP4"
        "video/x-matroska" -> "MKV"
        "video/webm" -> "WebM"
        "audio/mpeg" -> "MP3"
        "audio/mp4", "audio/x-m4a" -> "M4A"
        "audio/flac" -> "FLAC"
        "audio/ogg", "application/ogg" -> "OGG"
        "audio/wav", "audio/x-wav" -> "WAV"
        else -> mimeType?.substringAfter('/')?.uppercase().orEmpty()
    }

    fun resolution(metadata: LocalMediaTechnicalMetadata): String {
        if (metadata.width <= 0 || metadata.height <= 0) return ""
        val rotated = metadata.rotation == 90 || metadata.rotation == 270
        val width = if (rotated) metadata.height else metadata.width
        val height = if (rotated) metadata.width else metadata.height
        return "$width × $height"
    }
}
