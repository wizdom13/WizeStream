/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.autoplay

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.services.rss.RssLinks
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.playqueue.LazyQueueItems
import org.schabi.newpipe.player.playqueue.PlayQueueItem

/** Context-only ranking is deterministic and works without local recommendation data. */
object AutoplayCandidates {
    private const val MAX_CANDIDATES = 100
    private val words = Regex("[^\\p{L}\\p{N}]+")
    private val filler = setOf("the", "and", "for", "with", "video", "official", "from", "this")

    @JvmStatic
    fun rank(
        source: StreamInfo,
        related: List<InfoItem>?,
        queued: List<PlayQueueItem>,
        shorts: Boolean
    ): List<StreamInfoItem> = rankConfigured(source, related, queued, shorts, AutoplaySettings())

    internal fun rankConfigured(
        source: StreamInfo,
        related: List<InfoItem>?,
        queued: List<PlayQueueItem>,
        shorts: Boolean,
        settings: AutoplaySettings
    ): List<StreamInfoItem> {
        val candidates = related.orEmpty().asSequence().filterIsInstance<StreamInfoItem>()
            .filter { eligible(source, it, shorts, settings) }
            .distinctBy { it.serviceId to it.url }.take(MAX_CANDIDATES).toList()
        val queuedUrls = LazyQueueItems.matchingRemoteUrls(queued, source.serviceId, candidates.mapTo(HashSet()) { it.url })
        val sourceTerms = tokens("${source.name} ${source.category} ${source.tags.orEmpty().take(20).joinToString(" ")}")
        val remaining = candidates.filterNot { it.url in queuedUrls }
        // Podcast siblings retain the publisher's order unless music mode was explicitly selected.
        if (RssLinks.isEpisodeUrl(source.url) && settings.mode != AutoplaySettings.Mode.MUSIC) return remaining
        val music = settings.mode == AutoplaySettings.Mode.MUSIC || MusicAutoplayPolicy.isMusicSource(source)
        return remaining
            .filter { !music || MusicAutoplayPolicy.eligible(source, it) }
            .map { item ->
                val musicScore = if (music) MusicAutoplayPolicy.score(source, item) else 0.0
                item to contextualScore(source, item, sourceTerms) + musicScore
            }
            .sortedByDescending { it.second }.map { it.first }
    }

    private fun eligible(source: StreamInfo, item: StreamInfoItem, shorts: Boolean, settings: AutoplaySettings): Boolean = (source.serviceId < 0 || item.serviceId == source.serviceId) && item.url != source.url &&
        item.url.isNotBlank() && !item.requiresMembership() && item.upcomingStatus != true &&
        item.isShortFormContent == shorts &&
        item.streamType in setOf(StreamType.VIDEO_STREAM, StreamType.AUDIO_STREAM) &&
        settings.allowsDuration(source.duration, item.duration) && settings.allowsMode(source, item)

    internal fun durationAllowed(current: Long, next: Long): Boolean {
        if (current <= 0 || next <= 0) return true
        val cap = maxOf(600.0, current.toDouble() * 3)
        return next <= cap
    }

    internal fun contextualScore(source: StreamInfo, item: StreamInfoItem, sourceTerms: Set<String> = tokens(source.name.orEmpty())): Double {
        val candidateTerms = tokens("${item.name} ${item.uploaderName}")
        val matches = sourceTerms.intersect(candidateTerms).size
        val topic = if (sourceTerms.isEmpty() || candidateTerms.isEmpty()) {
            0.0
        } else {
            matches.toDouble() / maxOf(sourceTerms.size, candidateTerms.size)
        }
        val channel = if (!source.uploaderUrl.isNullOrBlank() && source.uploaderUrl == item.uploaderUrl) 2.0 else 0.0
        val type = if (source.streamType == item.streamType) 0.5 else 0.0
        val duration = if (source.duration > 0 && item.duration > 0) {
            -abs(ln(item.duration.toDouble() / source.duration.toDouble()))
        } else if (source.duration > 0) {
            -1.0
        } else {
            0.0
        }
        return topic * 5 + channel + type + duration
    }

    internal fun tokens(text: String): Set<String> = text.take(4_096).lowercase(Locale.ROOT).split(words)
        .filter { it.length in 2..40 && it !in filler }.take(60).toSet()
}
