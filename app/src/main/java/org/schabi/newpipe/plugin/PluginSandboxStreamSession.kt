/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import androidx.annotation.WorkerThread
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Detail
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Media
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.MediaKind
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Operation
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Result

/** Detach display metadata from the session-owned media descriptors. */
internal class PluginSandboxStreamSession(
    private val serviceId: Int,
    private val isCurrent: () -> Boolean,
    private val extract: (Operation, String) -> Result,
    private val playback: () -> PluginSandboxPlayback
) {
    @WorkerThread
    fun open(url: String): Prepared {
        checkCurrent()
        val result = extract(Operation.STREAM, url)
        checkCurrent()
        val detail = requireNotNull(result.detail)
        val item = PluginSandboxListingItems.detach(serviceId, detail.item) as StreamInfoItem
        val type = requireNotNull(detail.item.streamType)
        require(type != StreamType.NONE)
        // Never infer that content with an unknown rating is unrestricted.
        val age = requireNotNull(detail.ageLimit)
        val info = StreamInfo(serviceId, item.url, url, type, detail.id, item.name, age).apply {
            setDuration(item.duration)
            setViewCount(item.viewCount)
            setUploaderName(item.uploaderName)
            setUploaderUrl(item.uploaderUrl)
            setUploadDate(item.uploadDate)
            setRequiresMembership(item.requiresMembership())
            setShortFormContent(item.isShortFormContent)
            setUpcomingStatus(item.upcomingStatus)
            setDescription(Description(detail.description, Description.PLAIN_TEXT))
            setTags(detail.tags.toList())
            detail.category?.let(::setCategory)
            detail.contentLanguage?.let { setLanguageInfo(Locale.forLanguageTag(it)) }
            detail.privacy?.let(::setPrivacy)
            setRelatedItems(result.items.map { PluginSandboxListingItems.detach(serviceId, it) })
            setSupportRelatedItems(relatedItems.isNotEmpty())
            setSupportComments(false)
            setSupportBulletComments(false)
        }
        // In particular, do not populate StreamInfo's ordinary media or image URL fields.
        // Those are used by existing unbrokered download, cast and playback paths.
        checkCurrent()
        return Prepared(info, detail, isCurrent, playback)
    }

    private fun checkCurrent() {
        if (!isCurrent()) throw IOException("Isolated plugin session retired")
    }

    data class Choice(val index: Int, val kind: MediaKind, val delivery: DeliveryMethod, val format: MediaFormat?, val label: String, val bitrate: Int)

    /** Valid only while the original host session remains authorized. */
    internal class Prepared(
        val info: StreamInfo,
        private val detail: Detail,
        private val isCurrent: () -> Boolean,
        private val playback: () -> PluginSandboxPlayback
    ) {
        val choices: List<Choice>
            get() = detail.media.mapIndexedNotNull { index, media ->
                if (media.requiresHeaders) null else Choice(index, media.kind, media.delivery, media.format, media.label, media.bitrate)
            }

        val hasHls: Boolean get() = !detail.manifestRequiresHeaders && detail.hls != null
        val hasDash: Boolean get() = !detail.manifestRequiresHeaders && detail.dash != null

        @WorkerThread
        fun source(primary: Int, audio: Int? = null, subtitles: List<Int> = emptyList()): MediaSource {
            checkCurrent()
            val selected = media(primary)
            require(selected.kind != MediaKind.SUBTITLE)
            require(audio == null || selected.kind == MediaKind.VIDEO_ONLY)
            val selectedAudio = audio?.let { media(it).also { value -> require(value.kind == MediaKind.AUDIO) } }
            require(subtitles.size <= detail.media.size && subtitles.distinct().size == subtitles.size)
            val captions = subtitles.map { media(it).also { value -> require(value.kind == MediaKind.SUBTITLE) } }

            val resolver = playback()
            val sources = buildList {
                add(resolver.source(selected))
                selectedAudio?.let { add(resolver.source(it)) }
                captions.forEach { add(resolver.subtitle(it)) }
            }
            checkCurrent()
            return if (sources.size == 1) sources.single() else MergingMediaSource(*sources.toTypedArray())
        }

        /**
         * Brokered transfer primitive for an eventual transactional download destination.
         * A successful return is required before the host may publish any staged file.
         */
        @WorkerThread
        fun copyProgressive(index: Int, output: OutputStream, limit: Long, cancelled: () -> Boolean): Long {
            checkCurrent()
            require(info.ageLimit == 0 && !info.requiresMembership())
            require(info.streamType == StreamType.VIDEO_STREAM || info.streamType == StreamType.AUDIO_STREAM)
            val chosen = media(index)
            return playback().copyProgressive(chosen, output, limit) { isCurrent() && !cancelled() }
        }

        @WorkerThread
        fun live(preferHls: Boolean): MediaSource {
            checkCurrent()
            return playback().live(detail, preferHls).also { checkCurrent() }
        }

        private fun media(index: Int): Media {
            val value = detail.media.getOrNull(index) ?: throw IllegalArgumentException("Unknown isolated media choice")
            require(!value.requiresHeaders)
            return value
        }

        private fun checkCurrent() {
            if (!isCurrent()) throw IOException("Isolated plugin session retired")
        }
    }
}
