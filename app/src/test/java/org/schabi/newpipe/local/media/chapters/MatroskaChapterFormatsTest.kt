/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media.chapters

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.local.media.chapters.ChapterFixtures.MemorySource
import org.schabi.newpipe.local.media.chapters.ChapterFixtures.u64

class MatroskaChapterFormatsTest {
    @Test
    fun completeFfmpegMkvUsesTheSameChapterMarkersAsFfprobe() {
        val data = ChapterFixtures.real("simple.mkv")
        val source = MemorySource(data)
        assertEquals(ChapterFixtures.expected, EmbeddedChapterParser.read(source, 4000))
        assertTrue(source.bytesRead < data.size)
    }

    @Test
    fun defaultEditionAndNestedVisibleLocalMarkersUseNanosecondTimes() {
        val first = edition(atom(0, "Wrong"))
        val chosen = element(
            0x45b9,
            field(0x45db, 1) +
                atom(0, "Parent", atom(1_500_123_456, "Nested")) +
                atom(2_000_000_000, "Hidden", field(0x98, 1)) +
                atom(2_500_000_000, "Disabled", field(0x4598, 0)) +
                atom(3_000_000_000, "Linked", element(0x6e67, ByteArray(16))) +
                atom(3_500_000_000, "Closing")
        )
        val data = file(element(0x1043a770, first + chosen))
        assertEquals(listOf(EmbeddedChapter(0, "Parent"), EmbeddedChapter(1500, "Nested"), EmbeddedChapter(3500, "Closing")), read(data))
        assertEquals(listOf(EmbeddedChapter(0, "Parent"), EmbeddedChapter(1500, "Nested")), read(data, 3500))
    }

    @Test
    fun seekHeadFindsChaptersWithoutReadingUnknownSizeClusterPayload() {
        val chapterData = element(0x1043a770, edition(atom(0, "Intro")))
        val cluster = id(0x1f43b675) + byteArrayOf(0xff.toByte())
        val dummy = seekHead(0)
        val index = seekHead((dummy.size + cluster.size + 100).toLong())
        assertEquals(dummy.size, index.size)
        val data = file(index + cluster + ByteArray(100) + chapterData, unknownSegment = true)
        assertEquals(listOf(EmbeddedChapter(0, "Intro")), read(data))
        assertTrue(read(file(cluster + ByteArray(100) + chapterData, unknownSegment = true)).isEmpty())
    }

    @Test
    fun finiteMultiGigabyteClusterIsSkippedWithPositionalReads() {
        val chapterData = element(0x1043a770, edition(atom(0, "Intro")))
        val payloadSize = 5L * 1024 * 1024 * 1024
        val segmentHeader = id(0x18538067) + byteArrayOf(0xff.toByte())
        val prefix = header() + segmentHeader + id(0x1f43b675) + size(payloadSize)
        val chapterOffset = prefix.size + payloadSize
        var bytesRead = 0
        val source = object : ChapterDataSource {
            override val length = chapterOffset + chapterData.size

            override fun readAt(offset: Long, count: Int): ByteArray? {
                bytesRead += count
                val (start, part) = if (offset < prefix.size) 0L to prefix else chapterOffset to chapterData
                val relative = offset - start
                check(relative >= 0 && relative <= part.size - count) { "Unexpected payload read" }
                return part.copyOfRange(relative.toInt(), relative.toInt() + count)
            }
        }
        assertEquals(listOf(EmbeddedChapter(0, "Intro")), EmbeddedChapterParser.read(source, 0))
        assertTrue(bytesRead < 512)
    }

    @Test
    fun orderedAndMalformedEditionsAndExcessiveNestingFailSoftly() {
        assertTrue(read(file(element(0x1043a770, edition(atom(0, "Ordered"), field(0x45dd, 1))))).isEmpty())
        assertTrue(read(file(element(0x1043a770, edition(atom(1_000_000_000, "Parent", atom(0, "Invalid child")))))).isEmpty())
        val valid = file(element(0x1043a770, edition(atom(0, "Intro"))))
        assertTrue(read(valid.copyOf(valid.size - 1)).isEmpty())
        var nested = atom(0, "Leaf")
        repeat(10) { nested = atom(0, "Parent", nested) }
        assertTrue(read(file(element(0x1043a770, edition(nested)))).isEmpty())
        val source = MemorySource(valid)
        assertTrue(EmbeddedChapterParser.read(source, 0) { true }.isEmpty())
        assertEquals(0, source.reads)
    }

    @Test
    fun subtitleFallbackUsesExplicitTrackMetadataWithoutReadingPayload() {
        val tracks = element(
            0x1654ae6b,
            element(0xae, field(0x83, 1) + element(0x86, "V_VP9".toByteArray())) +
                element(
                    0xae,
                    field(0x83, 17) + element(0x86, "S_TEXT/UTF8".toByteArray()) +
                        element(0x22b59c, "eng".toByteArray()) + element(0x22b59d, "en-GB".toByteArray()) +
                        field(0x55aa, 1) + field(0x88, 0)
                ) +
                element(0xae, field(0x83, 17) + element(0x86, "S_HDMV/PGS".toByteArray())) +
                element(0xae, field(0x83, 17) + element(0x86, "S_TEXT/ASS".toByteArray()) + field(0xb9, 0))
        )
        val source = MemorySource(file(tracks + element(0x1f43b675, ByteArray(32 * 1024))))
        assertEquals(
            listOf(
                MatroskaSubtitleTrack("en-GB", "application/x-subrip", forced = true, default = false),
                MatroskaSubtitleTrack("", "application/pgs", forced = false, default = true)
            ),
            EmbeddedChapterParser.readMatroskaSubtitleTracks(source)
        )
        assertTrue(source.bytesRead < 2048)
    }

    @Test
    fun subtitleFallbackHandlesMalformedAndCancelledContainers() {
        val tracks = element(0x1654ae6b, element(0xae, field(0x83, 17) + element(0x86, "S_TEXT/ASS".toByteArray())))
        val valid = file(tracks)
        assertTrue(EmbeddedChapterParser.readMatroskaSubtitleTracks(MemorySource(valid.copyOf(valid.size - 1))).isEmpty())
        val source = MemorySource(valid)
        assertTrue(EmbeddedChapterParser.readMatroskaSubtitleTracks(source) { true }.isEmpty())
        assertEquals(0, source.reads)
        assertTrue(EmbeddedChapterParser.readMatroskaSubtitleTracks(MemorySource(ByteArray(10))).isEmpty())
    }

    private fun read(data: ByteArray, duration: Long = 0) = EmbeddedChapterParser.read(MemorySource(data), duration)

    private fun id(value: Int): ByteArray = (3 downTo 0).map { (value ushr (it * 8)).toByte() }
        .dropWhile { it == 0.toByte() }.toByteArray()

    private fun size(value: Long): ByteArray {
        val width = (1..8).first { value < (1L shl (7 * it)) - 1 }
        val encoded = value or (1L shl (7 * width))
        return ByteArray(width) { (encoded ushr (8 * (width - it - 1))).toByte() }
    }

    private fun element(id: Int, payload: ByteArray) = id(id) + size(payload.size.toLong()) + payload

    private fun field(id: Int, value: Long) = element(id, u64(value))

    private fun header() = element(0x1a45dfa3, element(0x4282, "matroska".toByteArray()))

    private fun file(payload: ByteArray, unknownSegment: Boolean = false) = header() +
        if (unknownSegment) id(0x18538067) + byteArrayOf(0xff.toByte()) + payload else element(0x18538067, payload)

    private fun edition(vararg fields: ByteArray) = element(0x45b9, fields.fold(byteArrayOf()) { a, b -> a + b })

    private fun atom(start: Long, title: String, vararg extra: ByteArray) = element(
        0xb6,
        field(0x91, start) + element(0x80, element(0x85, title.toByteArray(Charsets.UTF_8))) +
            extra.fold(byteArrayOf()) { a, b -> a + b }
    )

    private fun seekHead(position: Long) = element(0x114d9b74, element(0x4dbb, element(0x53ab, id(0x1043a770)) + field(0x53ac, position)))
}
