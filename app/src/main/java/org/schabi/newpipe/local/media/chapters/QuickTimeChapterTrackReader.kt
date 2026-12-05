/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media.chapters

import java.io.IOException
import java.nio.charset.Charset

/** Reads only explicitly referenced, self-contained chapter text tracks and their sample tables. */
internal object QuickTimeChapterTrackReader {
    fun read(
        length: Long?,
        bytes: (Long, Int) -> ByteArray,
        structure: () -> Unit,
        decode: (ByteArray, Charset) -> String
    ): List<EmbeddedChapter> = if (length == null) emptyList() else Reader(length, bytes, structure, decode).read()

    private const val MAX_SAMPLES = EmbeddedChapterParser.MAX_CHAPTERS
    private const val MAX_SAMPLE_BYTES = 128 * 1024

    private data class Box(val type: String, val start: Long, val end: Long) {
        val size get() = end - start
    }

    private data class Track(val id: Long, val box: Box, val media: Box, val handler: String)
    private data class ChunkRun(val first: Int, val count: Int)
    private data class Sample(val offset: Long, val size: Int, val ticks: Long)
    private data class Edit(val mediaStart: Long = 0, val leadMillis: Long = 0, val durationMillis: Long = Long.MAX_VALUE)

    private class Reader(
        private val length: Long,
        private val bytes: (Long, Int) -> ByteArray,
        private val structure: () -> Unit,
        private val decode: (ByteArray, Charset) -> String
    ) {
        fun read(): List<EmbeddedChapter> {
            val root = boxes(0, length)
            val movie = root.one("moov") ?: return emptyList()
            // Fragmented sample runs require a different timeline and offset resolver.
            if (root.any { it.type == "moof" }) return emptyList()
            val mediaData = root.filter { it.type == "mdat" }
            if (mediaData.isEmpty()) return emptyList()
            val children = children(movie)
            val movieScale = scale(children.one("mvhd") ?: return emptyList())
            val trackBoxes = children.filter { it.type == "trak" }
            if (trackBoxes.size > 128) invalid()
            val tracks = trackBoxes.mapNotNull { track ->
                val fields = children(track)
                val header = fields.one("tkhd") ?: return@mapNotNull null
                val id = versionedU32(header)
                if (id == 0L) invalid()
                val media = fields.one("mdia") ?: return@mapNotNull null
                val handler = children(media).one("hdlr") ?: return@mapNotNull null
                Track(id, track, media, read(handler, 8, 4).ascii(0, 4))
            }
            if (tracks.map { it.id }.distinct().size != tracks.size) invalid()
            val targets = linkedSetOf<Long>()
            for (track in tracks.filter { it.handler == "vide" || it.handler == "soun" }) {
                val reference = children(track.box).one("tref") ?: continue
                val chapter = children(reference).one("chap") ?: continue
                if (chapter.size !in 4..(MAX_SAMPLES * 4L) || chapter.size % 4 != 0L) invalid()
                val ids = read(chapter, 0, chapter.size.toInt())
                for (offset in ids.indices step 4) {
                    val target = ids.u32(offset)
                    if (target != track.id && target != 0L) targets.add(target)
                }
                if (targets.size > MAX_SAMPLES) invalid()
            }
            val selected = targets.asSequence().mapNotNull { id ->
                tracks.firstOrNull { it.id == id && it.handler in setOf("text", "sbtl", "subt") }
            }.firstOrNull() ?: return emptyList()
            return chapters(selected, movieScale, mediaData)
        }

        private fun chapters(track: Track, movieScale: Long, mediaData: List<Box>): List<EmbeddedChapter> {
            val mediaFields = children(track.media)
            val timeScale = scale(mediaFields.one("mdhd") ?: invalid())
            val mediaInfo = mediaFields.one("minf") ?: invalid()
            val info = children(mediaInfo)
            val table = children(info.one("stbl") ?: invalid())
            // Only conventional, self-contained QuickTime text/tx3g sample descriptions.
            val stsd = table.one("stsd") ?: invalid()
            val descriptions = entries(stsd, 1)
            val description = descriptions.single()
            if (description.type !in setOf("text", "tx3g")) return emptyList()
            val referenceIndex = read(description, 6, 2).u16(0)
            val references = entries(children(info.one("dinf") ?: invalid()).one("dref") ?: invalid(), 128)
            val reference = references.getOrNull(referenceIndex - 1) ?: invalid()
            if (reference.type !in setOf("url ", "alis") || reference.size != 4L || read(reference, 0, 4).u32(0) != 1L) return emptyList()

            val sizes = sampleSizes(table.one("stsz") ?: invalid())
            val times = sampleTimes(table.one("stts") ?: invalid(), sizes.size)
            table.one("ctts")?.let { composition ->
                val data = tableData(composition, 8, MAX_SAMPLES, allowVersionOne = true)
                var count = 0L
                for (offset in 8 until data.size step 8) {
                    count += data.u32(offset)
                    if (data.u32(offset + 4) != 0L || count > sizes.size) invalid()
                }
                if (count != sizes.size.toLong()) invalid()
            }
            val stco = table.one("stco")
            val co64 = table.one("co64")
            if ((stco == null) == (co64 == null)) invalid()
            val offsets = chunkOffsets(stco ?: co64 ?: invalid(), co64 != null)
            val runs = chunkRuns(table.one("stsc") ?: invalid(), offsets.size)
            val samples = mutableListOf<Sample>()
            var run = 0
            for ((index, chunk) in offsets.withIndex()) {
                structure()
                if (run + 1 < runs.size && runs[run + 1].first == index + 1) run++
                var offset = chunk
                repeat(runs[run].count) {
                    val sampleIndex = samples.size
                    if (sampleIndex >= sizes.size) invalid()
                    val size = sizes[sampleIndex]
                    if (mediaData.none { offset >= it.start && offset <= it.end - size }) invalid()
                    samples += Sample(offset, size, times[sampleIndex])
                    offset = checkedAdd(offset, size.toLong())
                }
            }
            if (samples.size != sizes.size) invalid()
            val sorted = samples.sortedBy { it.offset }
            for (index in 1 until sorted.size) {
                if (sorted[index - 1].offset + sorted[index - 1].size > sorted[index].offset) invalid()
            }
            val edit = edit(track.box, movieScale)
            return samples.mapNotNull { sample ->
                structure()
                if (sample.ticks < edit.mediaStart) return@mapNotNull null
                val time = millis(sample.ticks - edit.mediaStart, timeScale)
                if (time >= edit.durationMillis) return@mapNotNull null
                val titleLength = bytes(sample.offset, 2).u16(0)
                if (titleLength > sample.size - 2) invalid()
                val title = bytes(sample.offset + 2, titleLength)
                val charset = if (title.size >= 2 && title.u16(0) in setOf(0xfeff, 0xfffe)) Charsets.UTF_16 else Charsets.UTF_8
                EmbeddedChapter(checkedAdd(edit.leadMillis, time), decode(title, charset))
            }
        }

        private fun entries(box: Box, max: Int): List<Box> {
            val head = read(box, 0, 8)
            if (head.u32(0) != 0L || head.u32(4) !in 1..max.toLong()) invalid()
            val entries = boxes(box.start + 8, box.end)
            if (entries.size.toLong() != head.u32(4)) invalid()
            return entries
        }

        private fun sampleSizes(box: Box): List<Int> {
            val head = read(box, 0, 12)
            val fixed = head.u32(4)
            val count = head.u32(8)
            if (head.u32(0) != 0L || count !in 1..MAX_SAMPLES.toLong()) invalid()
            val data = if (fixed == 0L) {
                if (box.size != 12 + 4 * count) invalid()
                read(box, 12, (4 * count).toInt())
            } else {
                if (box.size != 12L) invalid()
                null
            }
            return List(count.toInt()) { index ->
                val size = data?.u32(index * 4) ?: fixed
                if (size !in 2..MAX_SAMPLE_BYTES.toLong()) invalid()
                size.toInt()
            }
        }

        private fun sampleTimes(box: Box, count: Int): List<Long> {
            val data = tableData(box, 8, count)
            val result = mutableListOf<Long>()
            var ticks = 0L
            for (offset in 8 until data.size step 8) {
                val samples = data.u32(offset)
                val delta = data.u32(offset + 4)
                if (samples !in 1..(count - result.size).toLong() || delta == 0L) invalid()
                repeat(samples.toInt()) {
                    result += ticks
                    ticks = checkedAdd(ticks, delta)
                }
            }
            if (result.size != count) invalid()
            return result
        }

        private fun chunkOffsets(box: Box, wide: Boolean): List<Long> {
            val width = if (wide) 8 else 4
            val data = tableData(box, width, MAX_SAMPLES)
            return (8 until data.size step width).map { if (wide) data.u64(it) else data.u32(it) }
        }

        private fun chunkRuns(box: Box, count: Int): List<ChunkRun> {
            val data = tableData(box, 12, count)
            var previous = 0L
            return (8 until data.size step 12).map { offset ->
                val first = data.u32(offset)
                val samples = data.u32(offset + 4)
                if (first <= previous || first > count || previous == 0L && first != 1L ||
                    samples !in 1..MAX_SAMPLES.toLong() || data.u32(offset + 8) != 1L
                ) {
                    invalid()
                }
                previous = first
                ChunkRun(first.toInt(), samples.toInt())
            }
        }

        private fun tableData(box: Box, entryWidth: Int, maxEntries: Int, allowVersionOne: Boolean = false): ByteArray {
            val header = read(box, 0, 8)
            val flags = header.u32(0)
            val count = header.u32(4)
            if (flags != 0L && !(allowVersionOne && flags == 0x01000000L) ||
                count !in 1..maxEntries.toLong() || box.size != 8 + count * entryWidth
            ) {
                invalid()
            }
            return read(box, 0, box.size.toInt())
        }

        private fun edit(track: Box, movieScale: Long): Edit {
            val container = children(track).one("edts") ?: return Edit()
            val box = children(container).one("elst") ?: return Edit()
            val header = read(box, 0, 8)
            val version = header.u32(0)
            if (version != 0L && version != 0x01000000L) invalid()
            val wide = version != 0L
            val width = if (wide) 20 else 12
            val count = header.u32(4)
            if (count !in 1..2 || box.size != 8 + count * width) invalid()
            val data = read(box, 8, (count * width).toInt())
            var lead = 0L
            for (index in 0 until count.toInt()) {
                val offset = index * width
                val duration = if (wide) data.u64(offset) else data.u32(offset)
                val mediaOffset = offset + if (wide) 8 else 4
                val empty = (0 until if (wide) 8 else 4).all { data[mediaOffset + it] == 0xff.toByte() }
                val rateOffset = offset + width - 4
                if (data.u32(rateOffset) != 0x00010000L || duration == 0L) invalid()
                if (empty) {
                    if (index != 0 || count != 2L) invalid()
                    lead = millis(duration, movieScale)
                } else {
                    if (index != count.toInt() - 1) invalid()
                    val mediaStart = if (wide) {
                        data.u64(mediaOffset)
                    } else {
                        data.u32(mediaOffset).also { if (it >= 0x80000000L) invalid() }
                    }
                    return Edit(mediaStart, lead, millis(duration, movieScale))
                }
            }
            invalid()
        }

        private fun scale(box: Box): Long = versionedU32(box).also { if (it == 0L) invalid() }

        private fun versionedU32(box: Box): Long = when (read(box, 0, 1)[0].toInt()) {
            0 -> read(box, 12, 4).u32(0)
            1 -> read(box, 20, 4).u32(0)
            else -> invalid()
        }

        private fun millis(value: Long, scale: Long): Long {
            val seconds = value / scale
            if (seconds > Long.MAX_VALUE / 1000 - 1) invalid()
            return seconds * 1000 + value % scale * 1000 / scale
        }

        private fun children(parent: Box): List<Box> = boxes(parent.start, parent.end)

        private fun boxes(start: Long, end: Long): List<Box> {
            if (start < 0 || end < start || end > length) invalid()
            val result = mutableListOf<Box>()
            var offset = start
            while (offset < end) {
                structure()
                if (end - offset < 8) invalid()
                val header = bytes(offset, 8)
                val short = header.u32(0)
                val headerLength = if (short == 1L) 16 else 8
                if (end - offset < headerLength) invalid()
                val size = when (short) {
                    0L -> end - offset
                    1L -> bytes(offset + 8, 8).u64(0)
                    else -> short
                }
                if (size < headerLength || size > end - offset) invalid()
                result += Box(header.ascii(4, 4), offset + headerLength, offset + size)
                offset += size
            }
            return result
        }

        private fun List<Box>.one(type: String): Box? {
            val matches = filter { it.type == type }
            if (matches.size > 1) invalid()
            return matches.firstOrNull()
        }

        private fun read(box: Box, offset: Long, count: Int): ByteArray {
            if (offset < 0 || count < 0 || offset > box.size - count) invalid()
            return bytes(box.start + offset, count)
        }
    }

    private fun checkedAdd(a: Long, b: Long): Long {
        if (a < 0 || b < 0 || a > Long.MAX_VALUE - b) invalid()
        return a + b
    }

    private fun ByteArray.u8(index: Int): Int = this[index].toInt() and 255
    private fun ByteArray.u16(index: Int): Int = (u8(index) shl 8) or u8(index + 1)
    private fun ByteArray.u32(index: Int): Long = (0..3).fold(0L) { value, offset -> (value shl 8) or u8(index + offset).toLong() }
    private fun ByteArray.u64(index: Int): Long {
        if (u8(index) and 128 != 0) invalid()
        return (u32(index) shl 32) or u32(index + 4)
    }
    private fun ByteArray.ascii(index: Int, count: Int): String = String(this, index, count, Charsets.ISO_8859_1)
    private fun invalid(): Nothing = throw IOException("Unsupported or malformed QuickTime chapter table")
}
