/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.download

import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.SubtitlesStream

/** Inline subtitle text is a bounded UTF-8 input, never a downloader URL. */
internal object InlineCaptionSource {
    const val MAX_BYTES = 4 * 1024 * 1024
    const val SOURCE_ID = "inline-caption"
    private val formats = setOf(MediaFormat.VTT, MediaFormat.SRT, MediaFormat.TTML, MediaFormat.TRANSCRIPT1, MediaFormat.TRANSCRIPT2, MediaFormat.TRANSCRIPT3)

    fun supports(stream: SubtitlesStream): Boolean = !stream.isUrl && stream.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
        stream.format in formats && encodedSize(stream.content) in 1..MAX_BYTES

    fun bytes(stream: SubtitlesStream): ByteArray {
        require(supports(stream)) { "Inline captions must use a supported subtitle format and contain at most 4 MiB of UTF-8 text" }
        return stream.content.toByteArray(Charsets.UTF_8)
    }

    /** Counts without allocating a second copy of an oversized provider response. */
    fun encodedSize(content: String): Int {
        if (content.length > MAX_BYTES) return MAX_BYTES + 1
        var index = 0
        var bytes = 0
        while (index < content.length && bytes <= MAX_BYTES) {
            val value = content[index++]
            bytes += when {
                value.code < 0x80 -> 1

                value.code < 0x800 -> 2

                value.isHighSurrogate() && index < content.length && content[index].isLowSurrogate() -> {
                    index++
                    4
                }

                value.isSurrogate() -> 1

                // The UTF-8 encoder replaces an unpaired surrogate with '?'.
                else -> 3
            }
        }
        return bytes
    }
}
