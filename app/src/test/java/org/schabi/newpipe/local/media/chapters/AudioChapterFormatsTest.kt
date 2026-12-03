/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media.chapters

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.local.media.chapters.ChapterFixtures.MemorySource

class AudioChapterFormatsTest {
    @Test
    fun readsOpusAndVorbisCommentChapterPairsWithoutArtworkDecoding() {
        val comments = listOf("CHAPTER002NAME=Next", "CHAPTER001=00:00:00.125", "chapter001name=Intro", "CHAPTER002=00:00:03.500", "METADATA_BLOCK_PICTURE=not-a-picture")
        val opus = page("OpusHead".toByteArray() + ByteArray(11), 0, 2) +
            page("OpusTags".toByteArray() + fields(comments), 1, 0)
        val vorbis = page(byteArrayOf(1) + "vorbis".toByteArray() + ByteArray(23), 0, 2) +
            page(byteArrayOf(3) + "vorbis".toByteArray() + fields(comments) + byteArrayOf(1), 1, 0)
        val expected = listOf(EmbeddedChapter(125, "Intro"), EmbeddedChapter(3500, "Next"))
        for (data in listOf(opus, vorbis)) {
            assertEquals(expected, read(data))
            assertEquals(expected.take(1), read(data, 3500))
        }
    }

    @Test
    fun assemblesContinuedOpusTagsAndRejectsInvalidContinuation() {
        val packet = "OpusTags".toByteArray() + fields(listOf("TITLE=" + "x".repeat(300), "CHAPTER001=00:00:02.123", "CHAPTER001NAME=Part"))
        val head = page("OpusHead".toByteArray() + ByteArray(11), 0, 2)
        val first = rawPage(packet.copyOfRange(0, 255), byteArrayOf(255.toByte()), 1, 0)
        val remainder = packet.copyOfRange(255, packet.size)
        assertEquals(listOf(EmbeddedChapter(2123, "Part")), read(head + first + page(remainder, 2, 1)))
        assertTrue(read(head + first + page(remainder, 2, 0)).isEmpty())
        assertTrue(read(head + first + page(remainder, 3, 1)).isEmpty())
    }

    @Test
    fun flacUsesCommentChaptersOrCueTrackIndexOneRatherThanPregapAndLeadout() {
        val info = ByteArray(34).apply {
            this[10] = 11
            this[11] = 184.toByte() // 48000 Hz in the 20-bit STREAMINFO field.
        }
        val cue = ByteArray(395) + byteArrayOf(3) +
            track(0, 1, listOf(0L to 0, 480L to 1)) +
            track(48_000, 2, listOf(0L to 1)) +
            track(96_000, 255, emptyList())
        val prefix = "fLaC".toByteArray() + block(0, info)
        assertEquals(listOf(EmbeddedChapter(10, ""), EmbeddedChapter(1000, "")), read(prefix + block(5 or 128, cue)))
        val tags = fields(listOf("CHAPTER001=00:00:00.100", "CHAPTER001NAME=Named"))
        assertEquals(listOf(EmbeddedChapter(100, "Named")), read(prefix + block(5, cue) + block(4 or 128, tags)))
    }

    @Test
    fun truncatedConflictingOrOversizedCommentMetadataFailsSoftly() {
        val head = page("OpusHead".toByteArray() + ByteArray(11), 0, 2)
        val tags = page("OpusTags".toByteArray() + fields(listOf("CHAPTER001=00:00:01.000", "CHAPTER001=00:00:02.000")), 1, 0)
        assertTrue(read(head + tags).isEmpty())
        val valid = head + page("OpusTags".toByteArray() + fields(listOf("CHAPTER001=00:00:01.000")), 1, 0)
        assertTrue(read(valid.copyOf(valid.size - 1)).isEmpty())
        val source = MemorySource(valid)
        assertTrue(EmbeddedChapterParser.read(source, 0) { true }.isEmpty())
        assertEquals(0, source.reads)
    }

    private fun read(data: ByteArray, duration: Long = 0) = EmbeddedChapterParser.read(MemorySource(data), duration)

    private fun le32(value: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
    private fun be64(value: Long) = ByteBuffer.allocate(8).putLong(value).array()

    private fun fields(values: List<String>): ByteArray = le32(0) + le32(values.size) + values.fold(byteArrayOf()) { result, value ->
        val bytes = value.toByteArray()
        result + le32(bytes.size) + bytes
    }

    private fun page(packet: ByteArray, sequence: Int, flags: Int): ByteArray {
        val lacing = ByteArray(packet.size / 255 + 1) { index ->
            if (index < packet.size / 255) 255.toByte() else (packet.size % 255).toByte()
        }
        return rawPage(packet, lacing, sequence, flags)
    }

    private fun rawPage(packet: ByteArray, lacing: ByteArray, sequence: Int, flags: Int): ByteArray = "OggS".toByteArray() + byteArrayOf(0, flags.toByte()) + ByteArray(8) + le32(7) + le32(sequence) +
        ByteArray(4) + byteArrayOf(lacing.size.toByte()) + lacing + packet

    private fun block(type: Int, payload: ByteArray) = byteArrayOf(type.toByte(), (payload.size shr 16).toByte(), (payload.size shr 8).toByte(), payload.size.toByte()) + payload

    private fun track(offset: Long, number: Int, indices: List<Pair<Long, Int>>): ByteArray = be64(offset) + byteArrayOf(number.toByte()) + ByteArray(26) + byteArrayOf(indices.size.toByte()) +
        indices.fold(byteArrayOf()) { result, (indexOffset, index) -> result + be64(indexOffset) + byteArrayOf(index.toByte()) + ByteArray(3) }
}
