/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import android.content.Context
import androidx.preference.PreferenceManager
import java.util.Locale
import kotlin.math.ln
import org.schabi.newpipe.R
import org.schabi.newpipe.database.history.model.LocalMediaAffinityRow
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.recommendations.LocalRecommendations

/**
 * Read-only, device-local ordering for files already visible in the library.
 * Does not put file URIs into the provider recommendation model or fetch network metadata.
 */
internal class LocalMediaRecommendationOrder(
    rows: List<LocalMediaAffinityRow>,
    nowMillis: Long = System.currentTimeMillis(),
    likes: List<LocalFileLike> = emptyList()
) {
    private data class ArtistKey(val video: Boolean, val artist: String)
    private data class AlbumKey(val artist: ArtistKey, val album: String)
    private val tracks = mutableMapOf<String, Double>()
    private val likedTracks = likes.take(LocalFileLikesStore.MAX_LIKES).associateBy { it.uri }
    private val artists = mutableMapOf<ArtistKey, Double>()
    private val albums = mutableMapOf<AlbumKey, Double>()

    init {
        rows.take(200).forEach { row ->
            val video = when (row.streamType) {
                StreamType.VIDEO_STREAM -> true
                StreamType.AUDIO_STREAM -> false
                else -> return@forEach
            }
            if (row.watchCount <= 0L) return@forEach
            val ageDays = ((nowMillis.toDouble() - row.latestAccessMillis.toDouble()) / 86_400_000.0).coerceAtLeast(0.0)
            val weight = ln(1.0 + row.watchCount.coerceAtMost(20L)) / (1.0 + ageDays / 30.0)
            tracks[row.url] = weight
            val artist = normalized(row.artist)?.let { ArtistKey(video, it) } ?: return@forEach
            artists[artist] = ((artists[artist] ?: 0.0) + weight).coerceAtMost(5.0)
            normalized(row.album)?.let { album ->
                val key = AlbumKey(artist, album)
                albums[key] = ((albums[key] ?: 0.0) + weight).coerceAtMost(5.0)
            }
        }
        for (like in likedTracks.values) {
            val artist = normalized(like.artist)?.let { ArtistKey(like.isVideo, it) } ?: continue
            artists[artist] = ((artists[artist] ?: 0.0) + 2.0).coerceAtMost(5.0)
            normalized(like.album)?.let { album ->
                val key = AlbumKey(artist, album)
                albums[key] = ((albums[key] ?: 0.0) + 2.0).coerceAtMost(5.0)
            }
        }
    }

    fun score(item: LocalMediaItem): Double {
        val direct = (tracks[item.contentUri] ?: 0.0) * 2.0 +
            if (likedTracks[item.contentUri]?.matches(item) == true) 6.0 else 0.0
        val artist = normalized(item.artist)?.let { ArtistKey(item.isVideo, it) } ?: return direct
        val album = normalized(item.album)?.let { albums[AlbumKey(artist, it)] } ?: 0.0
        return direct + (artists[artist] ?: 0.0) + album
    }

    private fun normalized(value: String?): String? = value.orEmpty().trim().take(256)
        .lowercase(Locale.ROOT).takeIf { it.isNotBlank() && it != "<unknown>" && it != "unknown" }

    companion object {
        fun allowed(context: Context, profile: String = ProfileManager.getActiveProfileId(context)): Boolean = profile == ProfileManager.getActiveProfileId(context) &&
            LocalRecommendations.enabled(context) && !LocalRecommendations.setting(context, "paused") &&
            PreferenceManager.getDefaultSharedPreferences(context).getBoolean(context.getString(R.string.enable_watch_history_key), true)
    }
}
