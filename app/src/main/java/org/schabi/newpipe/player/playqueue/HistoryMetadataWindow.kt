/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.Serializable
import java.util.LinkedHashMap
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/** Keep lookup keys outside the window so queue scans never decompress display metadata. */
internal class HistoryMetadataWindow : Serializable {
    @Transient
    private var recent: LinkedHashMap<Page, ByteArray>? = null

    @Synchronized
    private fun bytes(page: Page): ByteArray {
        val cache = recent ?: LinkedHashMap<Page, ByteArray>(4, 0.75f, true).also { recent = it }
        cache[page]?.let { return it }
        val decoded = page.inflate()
        if (cache.size == MAX_PAGES) cache.remove(cache.keys.first())
        cache[page] = decoded
        return decoded
    }

    @Synchronized
    internal fun retainedBytes(): Int = recent?.values?.sumOf { it.size } ?: 0

    /** Each page is independent. Only one row's strings are reconstructed per item lookup. */
    internal class Page(
        private val window: HistoryMetadataWindow,
        private val compressed: ByteArray,
        private val size: Int
    ) : Serializable {
        fun inflate(): ByteArray {
            require(size in 1..PAGE_BYTES)
            val result = ByteArray(size)
            DataInputStream(InflaterInputStream(ByteArrayInputStream(compressed))).use { it.readFully(result) }
            return result
        }

        fun read(offset: Int): Details {
            val bytes = window.bytes(this)
            val input = DataInputStream(ByteArrayInputStream(bytes, offset, size - offset))
            fun string(): String? {
                val count = input.readInt()
                if (count == -1) return null
                require(count in 0..input.available() / 2)
                return String(CharArray(count) { input.readChar() })
            }
            return Details(checkNotNull(string()), checkNotNull(string()), string(), string(), string(), string(), string())
        }
    }

    internal class Details(
        val title: String,
        val uploader: String,
        val uploaderUrl: String?,
        val thumbnailUrl: String?,
        val mimeType: String?,
        val album: String?,
        val folder: String?
    ) : Serializable {
        fun encode(output: DataOutputStream): Boolean {
            val fields = arrayOf(title, uploader, uploaderUrl, thumbnailUrl, mimeType, album, folder)
            val size = fields.sumOf { 4L + 2L * (it?.length ?: 0) }
            if (size + output.size() > PAGE_BYTES) return false
            // Use UTF-16 code units to preserve the exact String, including unpaired surrogates.
            for (field in fields) {
                output.writeInt(field?.length ?: -1)
                if (field != null) output.writeChars(field)
            }
            return true
        }
    }

    fun pack(seeds: List<QueueItemSeed>, emit: (QueueItemSeed) -> Unit) {
        var start = 0
        while (start < seeds.size) {
            val buffer = ByteArrayOutputStream()
            val output = DataOutputStream(buffer)
            val offsets = IntArray(minOf(64, seeds.size - start))
            var count = 0
            while (count < offsets.size) {
                offsets[count] = output.size()
                if (!seeds[start + count].details().encode(output)) break
                count++
            }
            if (count == 0) {
                // An oversized row remains lossless and never expands the decompression budget.
                emit(seeds[start++])
                continue
            }
            val compressed = ByteArrayOutputStream()
            val encoder = Deflater(Deflater.BEST_SPEED)
            try {
                DeflaterOutputStream(compressed, encoder).use { buffer.writeTo(it) }
            } finally {
                encoder.end()
            }
            val page = Page(this, compressed.toByteArray(), buffer.size())
            repeat(count) { emit(seeds[start + it].packed(page, offsets[it])) }
            start += count
        }
    }

    companion object {
        const val PAGE_BYTES = 64 * 1024
        const val MAX_PAGES = 3
    }
}
