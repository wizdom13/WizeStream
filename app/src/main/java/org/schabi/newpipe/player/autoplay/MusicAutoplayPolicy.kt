/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.autoplay

import java.util.Locale
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.ProviderMusicMetadata
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/** Use explicit metadata first; never treat listening mode itself as evidence of music. */
internal object MusicAutoplayPolicy {
    private val nonMusic = setOf("podcast", "documentary", "audiobook", "lecture", "interview", "tutorial")
    private val musicWords = setOf("lyrics", "lyric", "song", "music", "remix", "instrumental", "acoustic", "audio")

    private fun musicProvider(serviceId: Int): Boolean = serviceId == ServiceList.SoundCloud.serviceId || serviceId == ServiceList.Bandcamp.serviceId

    fun isMusicSource(source: StreamInfo): Boolean = source.category.orEmpty().trim().equals("music", ignoreCase = true) ||
        ProviderMusicMetadata.forStream(source)?.let { it.artist != null || it.album != null || it.genre != null } == true ||
        musicProvider(source.serviceId) && source.streamType == StreamType.AUDIO_STREAM

    private fun sameChannel(source: StreamInfo, item: StreamInfoItem): Boolean = !source.uploaderUrl.isNullOrBlank() &&
        source.uploaderUrl == item.uploaderUrl

    private fun artistMatch(source: StreamInfo, item: StreamInfoItem): Boolean {
        val artist = ProviderMusicMetadata.forStream(source)?.artist ?: source.uploaderName ?: return false
        val artistTerms = AutoplayCandidates.tokens(artist)
        return artistTerms.isNotEmpty() &&
            AutoplayCandidates.tokens("${item.name} ${item.uploaderName}").containsAll(artistTerms)
    }

    fun eligible(source: StreamInfo, item: StreamInfoItem, requireMusicEvidence: Boolean = false): Boolean {
        val words = AutoplayCandidates.tokens(item.name.orEmpty())
        if (words.any { it in nonMusic }) return false
        if (source.duration in 1..720 &&
            (item.duration <= 0 || item.duration > maxOf(600L, source.duration * 2))
        ) {
            return false
        }
        return !item.albumUrl.isNullOrBlank() ||
            musicProvider(item.serviceId) && item.streamType == StreamType.AUDIO_STREAM ||
            words.any { it in musicWords } ||
            (!requireMusicEvidence || isMusicSource(source)) && (sameChannel(source, item) || artistMatch(source, item))
    }

    fun score(source: StreamInfo, item: StreamInfoItem): Double {
        val metadata = ProviderMusicMetadata.forStream(source)
        val artist = if (artistMatch(source, item)) 3.0 else 0.0
        val channel = if (sameChannel(source, item)) 2.0 else 0.0
        val title = item.name.orEmpty().lowercase(Locale.ROOT)
        val album = if (!metadata?.album.isNullOrBlank() &&
            title.contains(requireNotNull(metadata?.album).lowercase(Locale.ROOT))
        ) {
            1.0
        } else {
            0.0
        }
        val genre = if (!metadata?.genre.isNullOrBlank() &&
            AutoplayCandidates.tokens(title).containsAll(AutoplayCandidates.tokens(requireNotNull(metadata?.genre)))
        ) {
            1.0
        } else {
            0.0
        }
        return artist + channel + album + genre
    }
}
