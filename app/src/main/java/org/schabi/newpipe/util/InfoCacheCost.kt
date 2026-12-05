/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.util

import org.schabi.newpipe.extractor.Info
import org.schabi.newpipe.extractor.ListInfo
import org.schabi.newpipe.extractor.stream.StreamInfo

/** Conservative retention units, not an estimate of exact JVM heap bytes. */
object InfoCacheCost {
    @JvmStatic
    fun units(info: Info): Int {
        var elements = info.errors.size.toLong()
        var characters = info.name.orEmpty().length.toLong() + info.url.orEmpty().length
        var bodyBytes = 0L
        if (info is ListInfo<*>) {
            elements += info.relatedItems?.size ?: 0
            elements += info.nextPage?.ids?.size ?: 0
            elements += info.nextPage?.cookies?.size ?: 0
            bodyBytes += info.nextPage?.body?.size ?: 0
        }
        if (info is StreamInfo) {
            elements += info.relatedItems?.size ?: 0
            elements += info.videoStreams?.size ?: 0
            elements += info.videoOnlyStreams?.size ?: 0
            elements += info.audioStreams?.size ?: 0
            elements += info.subtitles?.size ?: 0
            elements += info.streamSegments?.size ?: 0
            elements += info.tags?.size ?: 0
            elements += info.partitions?.size ?: 0
            elements += info.replayHeatmap?.size ?: 0
            elements += info.previewFrames?.size ?: 0
            // Bound cost-calculation work too, even for pathological responses.
            info.previewFrames.orEmpty().take(64).forEach { elements += it.urls?.size ?: 0 }
            characters += info.description?.content.orEmpty().length
        }
        return (1L + (elements + 31) / 32 + (characters + 8191) / 8192 + (bodyBytes + 16383) / 16384)
            .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }
}
