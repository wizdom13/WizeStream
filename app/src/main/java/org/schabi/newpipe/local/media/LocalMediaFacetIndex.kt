/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.media

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import org.schabi.newpipe.R
import org.schabi.newpipe.download.OfflinePlaybackMetadata
import org.schabi.newpipe.fragments.detail.LocalMediaMetadataFormatter
import org.schabi.newpipe.fragments.detail.LocalMediaMetadataReader
import org.schabi.newpipe.fragments.detail.LocalMediaTechnicalMetadata

internal enum class LocalMediaFacet(@StringRes val label: Int, val metadata: Boolean = false, val codecs: Boolean = false) {
    FORMAT(R.string.local_media_metadata_format),
    LENGTH(R.string.local_media_metadata_length),
    TRACK(R.string.local_media_filter_track, true),
    DISC(R.string.local_media_filter_disc, true),
    COMPILATION(R.string.local_media_filter_compilation, true),
    RESOLUTION(R.string.local_media_metadata_resolution, true),
    ARTIST(R.string.local_media_sort_artist, true),
    GENRE(R.string.local_media_genres, true),
    AUDIO_CODEC(R.string.local_media_filter_audio_codec, true, true),
    VIDEO_CODEC(R.string.local_media_filter_video_codec, true, true);

    companion object {
        fun available(video: Boolean): List<LocalMediaFacet> = if (video) {
            listOf(FORMAT, LENGTH, RESOLUTION, ARTIST, GENRE, VIDEO_CODEC, AUDIO_CODEC)
        } else {
            listOf(TRACK, DISC, COMPILATION, FORMAT, LENGTH, AUDIO_CODEC)
        }
    }
}

/** Read only requested metadata, without artwork, on one worker across local-media views. */
internal class LocalMediaFacetReader(private val context: Context) {
    private data class Key(val uri: String, val codecs: Boolean)
    private data class Entry(val signature: String, val data: LocalMediaTechnicalMetadata)
    private val cache = LinkedHashMap<Key, Entry>(16, 0.75f, true)

    fun read(item: LocalMediaItem, facet: LocalMediaFacet): LocalMediaTechnicalMetadata {
        val key = Key(item.contentUri, facet.codecs)
        val before = OfflinePlaybackMetadata.identity(context, key.uri)?.signature
        val entry = cache[key]
        if (before != null && entry != null && entry.signature == before) return entry.data
        cache.remove(key)
        val data = LocalMediaMetadataReader.readForFacet(context, Uri.parse(key.uri), key.codecs)
        if (before == null) return data
        if (OfflinePlaybackMetadata.identity(context, key.uri)?.signature != before) return LocalMediaTechnicalMetadata()
        cache[key] = Entry(before, data)
        while (cache.size > 128) cache.remove(cache.keys.first())
        return data
    }

    companion object {
        val dispatcher = Dispatchers.IO.limitedParallelism(1)
    }
}

internal object LocalMediaFacetIndex {
    fun groups(
        items: List<LocalMediaItem>,
        facet: LocalMediaFacet,
        video: Boolean,
        string: (Int) -> String,
        cancelled: () -> Boolean,
        read: (LocalMediaItem) -> LocalMediaTechnicalMetadata
    ): List<LocalMediaGroup>? {
        val groups = linkedMapOf<String?, Pair<String, MutableList<LocalMediaItem>>>()
        for (item in items) {
            if (cancelled()) return null
            if (item.isVideo != video) continue
            val data = if (facet.metadata && !known(item, facet)) read(item) else LocalMediaTechnicalMetadata()
            if (cancelled()) return null
            val values = values(item, facet, data, string).map { it.trim().take(256) }
                .filter { it.isNotBlank() && !it.equals("<unknown>", true) }
                .distinctBy { it.lowercase(Locale.ROOT) }
            val keys: List<String?> = if (values.isEmpty()) listOf(null) else values
            for (value in keys) {
                val key = value?.lowercase(Locale.ROOT)
                groups.getOrPut(key) { (value ?: string(R.string.local_media_filter_unknown)) to mutableListOf() }.second += item
            }
        }
        return groups.map { (key, group) ->
            LocalMediaGroup(
                stableKey = "facet:${facet.name}:${key?.let { "value:$it" } ?: "unknown"}",
                title = group.first,
                subtitle = "",
                items = group.second.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, LocalMediaItem::title)),
                thumbnailUri = group.second.firstNotNullOfOrNull(LocalMediaItem::thumbnailUri),
                kind = if (video) LocalMediaGroupKind.VIDEO_FACET else LocalMediaGroupKind.AUDIO_FACET
            )
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, LocalMediaGroup::title)).takeUnless { cancelled() }
    }

    private fun known(item: LocalMediaItem, facet: LocalMediaFacet): Boolean = when (facet) {
        LocalMediaFacet.TRACK -> item.trackNumber > 0
        LocalMediaFacet.DISC -> item.discNumber > 0
        LocalMediaFacet.ARTIST -> item.artist.isNotBlank()
        LocalMediaFacet.GENRE -> item.genres.isNotEmpty()
        else -> false
    }

    private fun number(existing: Int, tag: String): String = (existing.takeIf { it > 0 } ?: tag.substringBefore('/').trim().toIntOrNull()?.takeIf { it > 0 })?.toString().orEmpty()

    private fun values(item: LocalMediaItem, facet: LocalMediaFacet, data: LocalMediaTechnicalMetadata, string: (Int) -> String): List<String> = when (facet) {
        LocalMediaFacet.GENRE -> item.genres.ifEmpty { LocalMediaGenreIndexer.parse(data.genre) }.toList()

        else -> listOf(
            when (facet) {
                LocalMediaFacet.FORMAT -> LocalMediaMetadataFormatter.format(item.mimeType)

                LocalMediaFacet.LENGTH -> when {
                    item.durationSeconds <= 0 -> ""
                    item.durationSeconds < 300 -> string(R.string.local_media_filter_length_short)
                    item.durationSeconds < 1800 -> string(R.string.local_media_filter_length_medium)
                    else -> string(R.string.local_media_filter_length_long)
                }

                LocalMediaFacet.TRACK -> number(item.trackNumber, data.trackNumber)

                LocalMediaFacet.DISC -> number(item.discNumber, data.discNumber)

                LocalMediaFacet.COMPILATION -> when (data.compilation.trim().lowercase(Locale.ROOT)) {
                    "1", "true", "yes" -> string(R.string.yes)
                    "0", "false", "no" -> string(R.string.no)
                    else -> ""
                }

                LocalMediaFacet.RESOLUTION -> LocalMediaMetadataFormatter.resolution(data)

                LocalMediaFacet.ARTIST -> item.artist.ifBlank { data.artist }

                LocalMediaFacet.AUDIO_CODEC -> data.audioCodec

                LocalMediaFacet.VIDEO_CODEC -> data.videoCodec

                LocalMediaFacet.GENRE -> error("Genre can have multiple values")
            }
        )
    }
}
