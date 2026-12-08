/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.media.chapters

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.concurrent.CancellationException

/** Container-declared subtitle track metadata; does not imply decoder support. */
internal data class MatroskaSubtitleTrack(
    val language: String,
    val mimeType: String,
    val forced: Boolean,
    val default: Boolean
)

/** Reads bounded embedded chapter and subtitle track metadata without decoding media payload. */
internal object EmbeddedChapterParser {
    const val MAX_CHAPTERS = 512
    const val MAX_TITLE_CODE_POINTS = 512
    private const val MAX_READ_BYTES = 4 * 1024 * 1024
    private const val MAX_PAYLOAD_BYTES = 128 * 1024
    private const val MAX_STRUCTURES = 4096
    private const val MAX_TOC_DEPTH = 8

    fun read(source: ChapterDataSource, durationMs: Long, cancelled: () -> Boolean = { Thread.currentThread().isInterrupted }): List<EmbeddedChapter> = try {
        val input = Budget(source, cancelled)
        val header = input.bytes(0, 10)
        val chapters = when {
            header.ascii(0, 3) == "ID3" -> readId3(input, header)
            header.ascii(4, 4) in setOf("ftyp", "moov", "mdat", "wide", "free", "skip") -> readMp4(input)
            header.ascii(0, 4) == "fLaC" -> readFlac(input)
            header.ascii(0, 4) == "OggS" -> readOgg(input)
            header.u32(0) == 0x1a45dfa3L -> Matroska(input).read()
            else -> emptyList()
        }
        checkChapterCancellation(cancelled)
        normalize(chapters, durationMs)
    } catch (_: InvalidData) {
        emptyList()
    } catch (_: IOException) {
        emptyList()
    } catch (_: CancellationException) {
        emptyList()
    }

    fun readMatroskaSubtitleTracks(
        source: ChapterDataSource,
        cancelled: () -> Boolean = { Thread.currentThread().isInterrupted }
    ): List<MatroskaSubtitleTrack> = try {
        val input = Budget(source, cancelled)
        if (input.bytes(0, 4).u32(0) == 0x1a45dfa3L) Matroska(input).readSubtitleTracks() else emptyList()
    } catch (_: InvalidData) {
        emptyList()
    } catch (_: IOException) {
        emptyList()
    } catch (_: CancellationException) {
        emptyList()
    }

    private fun readId3(input: Budget, header: ByteArray): List<EmbeddedChapter> {
        val version = header.u8(3)
        if (version !in 3..4 || header.u8(4) == 255) return emptyList()
        val flags = header.u8(5)
        // Whole-tag unsynchronisation changes physical frame boundaries. Unsupported tags
        // remain playable; do not mistake their encoded bytes for ordinary frame offsets.
        if (flags and 0x80 != 0 || flags and (if (version == 3) 0x1f else 0x0f) != 0) return emptyList()
        val end = 10L + header.syncSafe(6)
        input.requireRange(0, end + if (version == 4 && flags and 0x10 != 0) 10 else 0)
        var offset = 10L
        if (flags and 0x40 != 0) {
            val extended = input.bytes(offset, 4)
            val size = if (version == 4) extended.syncSafe(0).toLong() else extended.u32(0) + 4
            if (size < (if (version == 4) 6 else 10) || size > end - offset) invalid()
            offset += size
        }
        val identifiers = mutableSetOf<String>()
        val chapters = linkedMapOf<String, EmbeddedChapter>()
        val tables = linkedMapOf<String, Toc>()
        while (offset < end) {
            input.structure()
            if (end - offset < 10) {
                if (input.bytes(offset, (end - offset).toInt()).any { it != 0.toByte() }) invalid()
                break
            }
            val frame = input.bytes(offset, 10)
            if (frame.take(4).all { it == 0.toByte() }) break
            val id = frame.frameId()
            val size = frame.frameSize(version)
            if (size <= 0 || size > end - offset - 10) invalid()
            if (id == "CHAP" || id == "CTOC") {
                if (size > MAX_PAYLOAD_BYTES) invalid()
                val payload = framePayload(input.bytes(offset + 10, size.toInt()), frame.u8(9), version)
                if (payload != null) {
                    val cursor = Cursor(payload)
                    val element = cursor.identifier()
                    if (!identifiers.add(element)) invalid()
                    if (id == "CHAP") {
                        val start = cursor.u32()
                        val finish = cursor.u32()
                        cursor.skip(8) // Byte offsets are not trusted as seek destinations.
                        val title = readTitle(payload, cursor.position, version)
                        if (start != 0xffff_ffffL && (finish == 0xffff_ffffL || finish > start)) {
                            if (chapters.size >= MAX_CHAPTERS) invalid()
                            chapters[element] = EmbeddedChapter(start, title)
                        }
                    } else {
                        if (tables.size >= 64) invalid()
                        val tocFlags = cursor.u8()
                        if (tocFlags and 0xfc != 0) invalid()
                        val count = cursor.u8()
                        if (count == 0) invalid()
                        val children = List(count) { cursor.identifier() }
                        // Validate any nested frames even though a group title is not a chapter.
                        readTitle(payload, cursor.position, version)
                        tables[element] = Toc(tocFlags and 2 != 0, children)
                    }
                }
            }
            offset += 10 + size
        }
        if (tables.isEmpty()) return chapters.values.toList()
        val roots = tables.filterValues { it.root }.keys
        if (roots.size != 1) invalid()
        val result = mutableListOf<EmbeddedChapter>()
        val visited = mutableSetOf<String>()
        fun visit(id: String, depth: Int) {
            input.structure()
            if (depth > MAX_TOC_DEPTH || !visited.add(id)) invalid()
            chapters[id]?.let { result += it } ?: run {
                val table = tables[id] ?: invalid()
                table.children.forEach { visit(it, depth + 1) }
            }
        }
        visit(roots.single(), 0)
        return result
    }

    private fun readTitle(data: ByteArray, start: Int, version: Int): String {
        var offset = start
        var title = ""
        var frames = 0
        while (offset < data.size) {
            if (++frames > 64) invalid()
            if (data.size - offset < 10) {
                if (data.copyOfRange(offset, data.size).any { it != 0.toByte() }) invalid()
                break
            }
            val frame = data.copyOfRange(offset, offset + 10)
            if (frame.take(4).all { it == 0.toByte() }) break
            val id = frame.frameId()
            val size = frame.frameSize(version)
            if (size <= 0 || size > data.size - offset - 10) invalid()
            if (id == "TIT2" && title.isEmpty()) {
                framePayload(data.copyOfRange(offset + 10, offset + 10 + size.toInt()), frame.u8(9), version)?.let { payload ->
                    if (payload.isNotEmpty()) title = decodeId3Text(payload, version)
                }
            }
            offset += 10 + size.toInt()
        }
        return title
    }

    private fun framePayload(payload: ByteArray, flags: Int, version: Int): ByteArray? {
        // Compression, encryption, grouping and unknown format flags are deliberately unsupported.
        if (version == 3) return payload.takeIf { flags == 0 }
        if (flags and 0xfc != 0) return null
        var data = if (flags and 2 != 0) deUnsynchronize(payload) else payload
        if (flags and 1 != 0) {
            if (data.size < 4 || data.syncSafe(0) != data.size - 4) invalid()
            data = data.copyOfRange(4, data.size)
        }
        return data
    }

    private fun deUnsynchronize(data: ByteArray): ByteArray {
        val result = ByteArray(data.size)
        var source = 0
        var target = 0
        while (source < data.size) {
            val value = data[source++]
            result[target++] = value
            if (value == 0xff.toByte() && source < data.size && data[source] == 0.toByte()) source++
        }
        return result.copyOf(target)
    }

    private fun decodeId3Text(data: ByteArray, version: Int): String {
        val encoding = data.u8(0)
        val charset = when (encoding) {
            0 -> Charsets.ISO_8859_1
            1 -> Charsets.UTF_16
            2 -> if (version == 4) Charsets.UTF_16BE else return ""
            3 -> if (version == 4) Charsets.UTF_8 else return ""
            else -> return ""
        }
        if (encoding == 1 && (data.size < 3 || !(data[1] == 0xff.toByte() && data[2] == 0xfe.toByte() || data[1] == 0xfe.toByte() && data[2] == 0xff.toByte()))) return ""
        return decode(data.copyOfRange(1, data.size), charset)
    }

    private fun readMp4(input: Budget): List<EmbeddedChapter> {
        fun boxes(start: Long, end: Long?, depth: Int): List<EmbeddedChapter> {
            if (depth > 3) invalid()
            var offset = start
            while (end == null || offset < end) {
                input.structure()
                if (end != null && end - offset < 8) invalid()
                val header = input.optionalBytes(offset, 8) ?: return emptyList()
                val type = header.ascii(4, 4)
                val shortSize = header.u32(0)
                val headerSize = if (shortSize == 1L) 16L else 8L
                val size = when (shortSize) {
                    0L -> end?.minus(offset) ?: return emptyList()
                    1L -> input.bytes(offset + 8, 8).positiveU64(0)
                    else -> shortSize
                }
                if (size < headerSize || offset > Long.MAX_VALUE - size || end != null && size > end - offset) invalid()
                input.requireRange(offset, size)
                val next = offset + size
                val result = when {
                    depth == 0 && type == "moov" -> boxes(offset + headerSize, next, 1)

                    depth == 1 && type == "udta" -> boxes(offset + headerSize, next, 2)

                    depth == 2 && type == "chpl" -> {
                        val length = size - headerSize
                        if (length > MAX_PAYLOAD_BYTES) invalid()
                        readChpl(input.bytes(offset + headerSize, length.toInt()))
                    }

                    else -> emptyList()
                }
                if (result.isNotEmpty()) return result
                offset = next
            }
            return emptyList()
        }
        return boxes(0, input.length, 0).ifEmpty {
            QuickTimeChapterTrackReader.read(input.length, input::bytes, input::structure, ::decode)
        }
    }

    private fun readChpl(data: ByteArray): List<EmbeddedChapter> {
        val cursor = Cursor(data)
        val version = cursor.u8()
        if (version !in 0..1 || cursor.u8() != 0 || cursor.u8() != 0 || cursor.u8() != 0) return emptyList()
        if (version == 1) cursor.skip(4)
        val count = cursor.u8()
        var previous = -1L
        return List(count) {
            val ticks = cursor.u64() // Nero uses 100 ns units.
            if (ticks <= previous) invalid()
            previous = ticks
            val title = decode(cursor.bytes(cursor.u8()), Charsets.UTF_8)
            EmbeddedChapter(ticks / 10_000, title)
        }
    }

    /** Xiph CHAPTERnnn and CHAPTERnnnNAME tags; never decode embedded cover art. */
    private fun readCommentChapters(data: ByteArray, offset: Int, vorbis: Boolean = false): List<EmbeddedChapter> {
        val cursor = Cursor(data)
        cursor.skip(offset)
        cursor.skip(cursor.le32().takeIf { it <= MAX_PAYLOAD_BYTES }?.toInt() ?: invalid())
        val count = cursor.le32()
        if (count > MAX_STRUCTURES) invalid()
        val times = linkedMapOf<Int, Long>()
        val titles = mutableMapOf<Int, String>()
        val keyPattern = Regex("CHAPTER([0-9]{3})(NAME)?", RegexOption.IGNORE_CASE)
        val timePattern = Regex("([0-9]{1,6}):([0-5][0-9]):([0-5][0-9])(?:\\.([0-9]{1,9}))?")
        repeat(count.toInt()) {
            val size = cursor.le32()
            if (size > MAX_PAYLOAD_BYTES) invalid()
            val bytes = cursor.bytes(size.toInt())
            val equals = bytes.indexOf('='.code.toByte())
            if (equals !in 1..14 || bytes.size - equals - 1 > 4096) return@repeat
            val match = keyPattern.matchEntire(bytes.ascii(0, equals).uppercase(Locale.ROOT)) ?: return@repeat
            val id = match.groupValues[1].toInt()
            val value = decode(bytes.copyOfRange(equals + 1, bytes.size), Charsets.UTF_8)
            if (match.groupValues[2].isNotEmpty()) {
                val previous = titles.putIfAbsent(id, value)
                if (previous != null && previous != value) invalid()
            } else {
                val time = timePattern.matchEntire(value) ?: return@repeat
                val (h, m, s, fraction) = time.destructured
                val millis = h.toLong() * 3_600_000 + m.toLong() * 60_000 + s.toLong() * 1000 +
                    fraction.take(3).padEnd(3, '0').toLong()
                val previous = times.putIfAbsent(id, millis)
                if (previous != null && previous != millis) invalid()
            }
        }
        if (vorbis && cursor.u8() and 1 == 0) invalid()
        if (times.size > MAX_CHAPTERS) invalid()
        return times.map { (id, start) -> EmbeddedChapter(start, titles[id].orEmpty()) }
    }

    private fun readFlac(input: Budget): List<EmbeddedChapter> {
        var offset = 4L
        var sampleRate = 0
        var comments = emptyList<EmbeddedChapter>()
        var cueSheet = emptyList<EmbeddedChapter>()
        var first = true
        var last: Boolean
        do {
            input.structure()
            val block = input.bytes(offset, 4)
            last = block.u8(0) and 128 != 0
            val type = block.u8(0) and 127
            val size = (block.u8(1) shl 16) or (block.u8(2) shl 8) or block.u8(3)
            val start = offset + 4
            input.requireRange(start, size.toLong())
            if (first && (type != 0 || size != 34)) invalid()
            when (type) {
                0 -> {
                    if (!first || size != 34) invalid()
                    val info = input.bytes(start, size)
                    sampleRate = (info.u8(10) shl 12) or (info.u8(11) shl 4) or (info.u8(12) shr 4)
                    if (sampleRate !in 1..655350) invalid()
                }

                4 -> if (size <= MAX_PAYLOAD_BYTES) {
                    comments = readCommentChapters(input.bytes(start, size), 0)
                }

                5 -> if (size <= MAX_PAYLOAD_BYTES) {
                    cueSheet = readFlacCueSheet(input.bytes(start, size), sampleRate)
                }
            }
            first = false
            offset = start + size
        } while (!last)
        return comments.ifEmpty { cueSheet }
    }

    private fun readFlacCueSheet(data: ByteArray, sampleRate: Int): List<EmbeddedChapter> {
        if (sampleRate <= 0) invalid()
        val cursor = Cursor(data)
        cursor.skip(128 + 8)
        val cd = cursor.u8() and 128 != 0
        cursor.skip(258)
        val count = cursor.u8()
        if (count == 0) invalid()
        val leadOut = if (cd) 170 else 255
        val chapters = mutableListOf<EmbeddedChapter>()
        val trackNumbers = mutableSetOf<Int>()
        var previousOffset = -1L
        repeat(count) { trackIndex ->
            val trackOffset = cursor.u64()
            val number = cursor.u8()
            cursor.skip(12)
            val audio = cursor.u8() and 128 == 0
            cursor.skip(13)
            val indices = cursor.u8()
            if (trackOffset < previousOffset || number == 0 || !trackNumbers.add(number)) invalid()
            previousOffset = trackOffset
            if (trackIndex == count - 1) {
                if (number != leadOut || indices != 0) invalid()
            } else {
                if (number == leadOut || indices == 0 || cd && number !in 1..99) invalid()
                var previousIndex = -1
                var previousIndexOffset = -1L
                repeat(indices) {
                    val indexOffset = cursor.u64()
                    val index = cursor.u8()
                    cursor.skip(3)
                    if (indexOffset < previousIndexOffset || index <= previousIndex || indexOffset > Long.MAX_VALUE - trackOffset) invalid()
                    previousIndex = index
                    previousIndexOffset = indexOffset
                    if (index == 1 && audio) {
                        val samples = trackOffset + indexOffset
                        val seconds = samples / sampleRate
                        if (seconds > Long.MAX_VALUE / 1000 - 1) invalid()
                        val millis = seconds * 1000 + samples % sampleRate * 1000 / sampleRate
                        chapters += EmbeddedChapter(millis, "")
                    }
                }
            }
        }
        if (cursor.position != data.size) invalid()
        return chapters
    }

    /** Read only the first logical Vorbis/Opus stream's identification and comment packets. */
    private fun readOgg(input: Budget): List<EmbeddedChapter> {
        var offset = 0L
        var serial: Long? = null
        var previousSequence: Long? = null
        var codec = ""
        var packets = 0
        val packet = ByteArrayOutputStream()
        while (packets < 2) {
            input.structure()
            val header = input.bytes(offset, 27)
            if (header.ascii(0, 4) != "OggS" || header.u8(4) != 0) invalid()
            val flags = header.u8(5)
            val currentSerial = header.le32(14)
            val sequence = header.le32(18)
            val previous = previousSequence
            if (flags and 0xf8 != 0 || (flags and 1 != 0) != (packet.size() > 0)) invalid()
            if (serial == null) {
                if (flags and 2 == 0 || sequence != 0L) invalid()
                serial = currentSerial
            } else if (currentSerial != serial || previous == null || sequence != ((previous + 1) and 0xffff_ffffL) || flags and 2 != 0) {
                invalid()
            }
            previousSequence = sequence
            val lacing = input.bytes(offset + 27, header.u8(26))
            val bodySize = lacing.sumOf { it.toInt() and 255 }
            val body = input.bytes(offset + 27 + lacing.size, bodySize)
            var position = 0
            for (lace in lacing) {
                val size = lace.toInt() and 255
                if (packet.size() > MAX_PAYLOAD_BYTES - size) invalid()
                packet.write(body, position, size)
                position += size
                if (size < 255) {
                    val bytes = packet.toByteArray()
                    packet.reset()
                    if (packets++ == 0) {
                        codec = when {
                            bytes.size >= 19 && bytes.ascii(0, 8) == "OpusHead" -> "opus"
                            bytes.size >= 30 && bytes.u8(0) == 1 && bytes.ascii(1, 6) == "vorbis" -> "vorbis"
                            else -> return emptyList()
                        }
                    } else {
                        return when {
                            codec == "opus" && bytes.size >= 8 && bytes.ascii(0, 8) == "OpusTags" -> readCommentChapters(bytes, 8)
                            codec == "vorbis" && bytes.size >= 7 && bytes.u8(0) == 3 && bytes.ascii(1, 6) == "vorbis" -> readCommentChapters(bytes, 7, true)
                            else -> emptyList()
                        }
                    }
                }
            }
            offset += 27 + lacing.size + bodySize
            if (flags and 4 != 0) return emptyList()
        }
        return emptyList()
    }

    /** Simple Matroska chapters are timeline markers in nanoseconds, not scaled block times. */
    private class Matroska(private val input: Budget) {
        private data class Element(val id: Long, val start: Long, val end: Long?)
        private data class Edition(val fields: List<Element>, val default: Boolean)
        private var atoms = 0

        fun read(): List<EmbeddedChapter> = findLevelOne(CHAPTERS)?.let(::chapters).orEmpty()

        fun readSubtitleTracks(): List<MatroskaSubtitleTrack> {
            val tracks = findLevelOne(TRACKS) ?: return emptyList()
            val result = mutableListOf<MatroskaSubtitleTrack>()
            for (entry in children(tracks).filter { it.id == TRACK_ENTRY }) {
                val fields = children(entry)
                if (unique(fields, TRACK_TYPE)?.let(::unsigned) != 0x11L) continue
                if (!flag(fields, TRACK_ENABLED, true)) continue
                val codec = unique(fields, CODEC_ID)?.let { decode(payload(it, 128), Charsets.US_ASCII) } ?: continue
                val mime = when (codec) {
                    "S_TEXT/UTF8", "S_TEXT/ASCII" -> "application/x-subrip"
                    "S_TEXT/ASS", "S_ASS" -> "application/x-ass"
                    "S_TEXT/SSA", "S_SSA" -> "application/x-ssa"
                    "S_TEXT/WEBVTT", "D_WEBVTT/SUBTITLES", "D_WEBVTT/CAPTIONS" -> "text/vtt"
                    "S_HDMV/PGS" -> "application/pgs"
                    "S_VOBSUB" -> "application/vobsub"
                    "S_DVBSUB" -> "application/dvbsubs"
                    else -> continue
                }
                val language = (unique(fields, TRACK_LANGUAGE_IETF) ?: unique(fields, TRACK_LANGUAGE))
                    ?.let { decode(payload(it, 128), Charsets.UTF_8) }.orEmpty()
                result += MatroskaSubtitleTrack(
                    language,
                    mime,
                    flag(fields, TRACK_FORCED, false),
                    flag(fields, TRACK_DEFAULT, true)
                )
                if (result.size >= 64) break
            }
            return result
        }

        private fun findLevelOne(targetId: Long): Element? {
            val header = element(0, input.length) ?: return null
            if (header.id != EBML || header.end == null) invalid()
            val documentType = unique(children(header), DOC_TYPE) ?: return null
            val doc = payload(documentType, 32).ascii(0, size(documentType).toInt())
            if (doc != "matroska" && doc != "webm") return null
            var offset: Long = header.end
            while (true) {
                val next = element(offset, input.length) ?: return null
                if (next.id == SEGMENT) return segment(next, targetId)
                offset = next.end ?: return null
            }
        }

        private fun segment(segment: Element, targetId: Long): Element? {
            val limit = segment.end ?: input.length
            var offset = segment.start
            while (true) {
                val next = element(offset, limit) ?: return null
                if (next.id == targetId) return next
                if (next.id == SEEK_HEAD && next.end != null) {
                    val target = findIndexedElement(next, segment.start, limit, targetId)
                    if (target != null) return target
                }
                // A finite cluster can be skipped positionally. Never scan an unknown-size
                // cluster's payload when the index did not locate the requested metadata.
                if (next.id == SEGMENT) return null
                offset = next.end ?: return null
            }
        }

        private fun findIndexedElement(head: Element, segmentStart: Long, limit: Long?, targetId: Long): Element? {
            for (seek in children(head).filter { it.id == SEEK }) {
                val fields = children(seek)
                val id = unique(fields, SEEK_ID) ?: continue
                if (size(id) != 4L || unsigned(id) != targetId) continue
                val position = unique(fields, SEEK_POSITION)?.let(::unsigned) ?: continue
                if (position > Long.MAX_VALUE - segmentStart) continue
                val offset = segmentStart + position
                if (limit != null && offset >= limit) continue
                val candidate = element(offset, limit)
                if (candidate?.id == targetId && candidate.end != null) return candidate
            }
            return null
        }

        private fun chapters(chapters: Element): List<EmbeddedChapter> {
            val editions = children(chapters).filter { it.id == EDITION }.map { entry ->
                val fields = children(entry)
                Edition(fields, flag(fields, EDITION_DEFAULT, false))
            }
            val selected = editions.firstOrNull { it.default } ?: editions.firstOrNull() ?: return emptyList()
            // Ordered editions change the presentation timeline, and hidden editions are not
            // ordinary navigation entries. Neither may be represented as simple local seeks.
            if (flag(selected.fields, EDITION_ORDERED, false) || flag(selected.fields, EDITION_HIDDEN, false)) return emptyList()
            val result = mutableListOf<EmbeddedChapter>()
            for (atom in selected.fields.filter { it.id == CHAPTER_ATOM }) {
                chapter(atom, 0, 0, null, result)
            }
            return result
        }

        private fun chapter(atom: Element, depth: Int, parentStart: Long, parentEnd: Long?, result: MutableList<EmbeddedChapter>) {
            if (depth > MAX_TOC_DEPTH || ++atoms > MAX_CHAPTERS) invalid()
            val fields = children(atom)
            if (flag(fields, CHAPTER_HIDDEN, false) || !flag(fields, CHAPTER_ENABLED, true)) return
            // Never interpret a linked segment or chapter command as a local seek.
            if (fields.any { it.id == CHAPTER_SEGMENT_UUID || it.id == CHAPTER_SEGMENT_EDITION || it.id == CHAPTER_PROCESS }) return
            val start = unique(fields, CHAPTER_START)?.let(::unsigned) ?: invalid()
            val end = unique(fields, CHAPTER_END)?.let(::unsigned)
            if (start < parentStart || end != null && end < start ||
                parentEnd != null && (start > parentEnd || end != null && end > parentEnd)
            ) {
                invalid()
            }
            val title = fields.asSequence().filter { it.id == CHAPTER_DISPLAY }.mapNotNull { display ->
                unique(children(display), CHAP_STRING)?.let { decode(payload(it, MAX_PAYLOAD_BYTES), Charsets.UTF_8) }
            }.firstOrNull { it.isNotBlank() }.orEmpty()
            result += EmbeddedChapter(start / 1_000_000L, title)
            for (child in fields.filter { it.id == CHAPTER_ATOM }) {
                chapter(child, depth + 1, start, end ?: parentEnd, result)
            }
        }

        private fun flag(fields: List<Element>, id: Long, default: Boolean): Boolean {
            val field = unique(fields, id) ?: return default
            val value = unsigned(field)
            if (value !in 0..1) invalid()
            return value == 1L
        }

        private fun unique(fields: List<Element>, id: Long): Element? {
            val matches = fields.filter { it.id == id }
            if (matches.size > 1) invalid()
            return matches.firstOrNull()
        }

        private fun children(parent: Element): List<Element> {
            val end = parent.end ?: invalid()
            val result = mutableListOf<Element>()
            var offset = parent.start
            while (offset < end) {
                val child = element(offset, end) ?: invalid()
                result += child
                offset = child.end ?: invalid()
            }
            return result
        }

        private fun size(element: Element): Long = (element.end ?: invalid()) - element.start

        private fun payload(element: Element, limit: Int): ByteArray {
            val length = size(element)
            if (length > limit) invalid()
            return input.bytes(element.start, length.toInt())
        }

        private fun unsigned(element: Element): Long {
            if (size(element) !in 1..8) invalid()
            val data = payload(element, 8)
            if (data.size == 8 && data.u8(0) and 128 != 0) invalid()
            return data.fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 255) }
        }

        private fun width(first: Int, max: Int): Int {
            var marker = 128
            var width = 1
            while (marker != 0 && first and marker == 0) {
                marker = marker shr 1
                width++
            }
            if (marker == 0 || width > max) invalid()
            return width
        }

        private fun element(offset: Long, limit: Long?): Element? {
            if (offset == limit) return null
            if (offset < 0 || offset > Long.MAX_VALUE - 12 || limit != null && offset > limit) invalid()
            input.structure()
            val first = input.optionalBytes(offset, 1)?.u8(0) ?: if (limit == null) return null else invalid()
            val idWidth = width(first, 4)
            if (limit != null && idWidth.toLong() >= limit - offset) invalid()
            val id = input.bytes(offset, idWidth).fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 255) }
            val sizeOffset = offset + idWidth
            val firstSize = input.bytes(sizeOffset, 1).u8(0)
            val sizeWidth = width(firstSize, 8)
            val start = sizeOffset + sizeWidth
            if (limit != null && start > limit) invalid()
            val encodedSize = input.bytes(sizeOffset, sizeWidth)
            var length = (firstSize and (255 shr sizeWidth)).toLong()
            for (index in 1 until sizeWidth) {
                length = (length shl 8) or encodedSize.u8(index).toLong()
            }
            val unknown = (1L shl (7 * sizeWidth)) - 1
            val end = if (length == unknown) {
                null
            } else {
                if (start > Long.MAX_VALUE - length || limit != null && length > limit - start) invalid()
                input.requireRange(start, length)
                start + length
            }
            return Element(id, start, end)
        }

        private companion object {
            const val EBML = 0x1a45dfa3L
            const val DOC_TYPE = 0x4282L
            const val SEGMENT = 0x18538067L
            const val SEEK_HEAD = 0x114d9b74L
            const val SEEK = 0x4dbbL
            const val SEEK_ID = 0x53abL
            const val SEEK_POSITION = 0x53acL
            const val TRACKS = 0x1654ae6bL
            const val TRACK_ENTRY = 0xaeL
            const val TRACK_TYPE = 0x83L
            const val CODEC_ID = 0x86L
            const val TRACK_ENABLED = 0xb9L
            const val TRACK_LANGUAGE = 0x22b59cL
            const val TRACK_LANGUAGE_IETF = 0x22b59dL
            const val TRACK_FORCED = 0x55aaL
            const val TRACK_DEFAULT = 0x88L
            const val CHAPTERS = 0x1043a770L
            const val EDITION = 0x45b9L
            const val EDITION_DEFAULT = 0x45dbL
            const val EDITION_HIDDEN = 0x45bdL
            const val EDITION_ORDERED = 0x45ddL
            const val CHAPTER_ATOM = 0xb6L
            const val CHAPTER_START = 0x91L
            const val CHAPTER_END = 0x92L
            const val CHAPTER_HIDDEN = 0x98L
            const val CHAPTER_ENABLED = 0x4598L
            const val CHAPTER_SEGMENT_UUID = 0x6e67L
            const val CHAPTER_SEGMENT_EDITION = 0x6ebcL
            const val CHAPTER_PROCESS = 0x6944L
            const val CHAPTER_DISPLAY = 0x80L
            const val CHAP_STRING = 0x85L
        }
    }

    private fun normalize(chapters: List<EmbeddedChapter>, durationMs: Long): List<EmbeddedChapter> = chapters.asSequence()
        .filter { it.startMillis >= 0 && (durationMs <= 0 || it.startMillis < durationMs) }
        .sortedBy { it.startMillis }
        .groupBy { it.startMillis }
        .values.map { sameStart -> sameStart.firstOrNull { it.title.isNotBlank() } ?: sameStart.first() }
        .take(MAX_CHAPTERS)

    private fun decode(bytes: ByteArray, charset: Charset): String = try {
        val text = charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString().substringBefore('\u0000')
            .map { if (it.isISOControl() || it.isWhitespace()) ' ' else it }.joinToString("").trim()
        if (text.codePointCount(0, text.length) > MAX_TITLE_CODE_POINTS) text.substring(0, text.offsetByCodePoints(0, MAX_TITLE_CODE_POINTS)) else text
    } catch (_: java.nio.charset.CharacterCodingException) {
        ""
    }

    private data class Toc(val root: Boolean, val children: List<String>)

    private class Budget(private val source: ChapterDataSource, private val cancelled: () -> Boolean) {
        val length get() = source.length
        private var total = 0
        private var structures = 0
        fun structure() {
            checkChapterCancellation(cancelled)
            if (++structures > MAX_STRUCTURES) invalid()
        }
        fun requireRange(offset: Long, size: Long) {
            if (offset < 0 || size < 0 || offset > Long.MAX_VALUE - size || length?.let { offset > it - size } == true) invalid()
        }
        fun optionalBytes(offset: Long, count: Int): ByteArray? {
            checkChapterCancellation(cancelled)
            if (count < 0 || count > MAX_PAYLOAD_BYTES || total > MAX_READ_BYTES - count) invalid()
            requireRange(offset, count.toLong())
            total += count
            return source.readAt(offset, count)?.also { if (it.size != count) invalid() }
        }
        fun bytes(offset: Long, count: Int): ByteArray = optionalBytes(offset, count) ?: invalid()
    }

    private class Cursor(private val data: ByteArray) {
        var position = 0
            private set
        fun u8(): Int = bytes(1)[0].toInt() and 255
        fun u32(): Long = bytes(4).u32(0)
        fun le32(): Long = bytes(4).le32(0)
        fun u64(): Long = bytes(8).positiveU64(0)
        fun skip(count: Int) {
            bytes(count)
        }
        fun bytes(count: Int): ByteArray {
            if (count < 0 || count > data.size - position) invalid()
            return data.copyOfRange(position, position + count).also { position += count }
        }
        fun identifier(): String {
            val start = position
            while (position < data.size && data[position] != 0.toByte() && position - start <= 255) position++
            if (position == start || position >= data.size || position - start > 255) invalid()
            return data.ascii(start, position++ - start)
        }
    }

    private fun ByteArray.u8(offset: Int): Int = this[offset].toInt() and 255
    private fun ByteArray.le32(offset: Int): Long = u8(offset).toLong() or (u8(offset + 1).toLong() shl 8) or (u8(offset + 2).toLong() shl 16) or (u8(offset + 3).toLong() shl 24)
    private fun ByteArray.u32(offset: Int): Long = (u8(offset).toLong() shl 24) or (u8(offset + 1).toLong() shl 16) or (u8(offset + 2).toLong() shl 8) or u8(offset + 3).toLong()
    private fun ByteArray.positiveU64(offset: Int): Long {
        if (u8(offset) and 0x80 != 0) invalid()
        return (u32(offset) shl 32) or u32(offset + 4)
    }
    private fun ByteArray.syncSafe(offset: Int): Int {
        if ((0..3).any { u8(offset + it) and 0x80 != 0 }) invalid()
        return (u8(offset) shl 21) or (u8(offset + 1) shl 14) or (u8(offset + 2) shl 7) or u8(offset + 3)
    }
    private fun ByteArray.frameSize(version: Int): Long = if (version == 4) syncSafe(4).toLong() else u32(4)
    private fun ByteArray.frameId(): String {
        if ((0..3).any { u8(it) !in 65..90 && u8(it) !in 48..57 }) invalid()
        return ascii(0, 4)
    }
    private fun ByteArray.ascii(start: Int, count: Int): String = String(this, start, count, Charsets.ISO_8859_1)
    private class InvalidData : RuntimeException()
    private fun invalid(): Nothing = throw InvalidData()
}
