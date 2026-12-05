/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Mp3MetadataCopyTest {
    private val audio = byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte(), 0x64) +
        ByteArray(300) { it.toByte() }
    private val changes = Mp3MetadataCopy.Changes("New title", "", "", "Jazz")

    @Test
    fun supportedVersionsPreserveAudioAndUneditedFrames() {
        val other = frame("APIC", byteArrayOf(0, 1, 2, 3))
        for (version in 3..4) {
            val input = tag(version, frame("TIT2", byteArrayOf(0) + "Old".toByteArray()) + other) + audio
            val original = input.copyOf()
            val out = ByteArrayOutputStream()
            Mp3MetadataCopy.rewrite(input.inputStream(), out, changes)
            val bytes = out.toByteArray()
            assertArrayEquals(audio, bytes.takeLast(audio.size).toByteArray())
            assertTrue(bytes.asList().windowed(other.size).any { it == other.asList() })
            assertEquals(version.toByte(), bytes[3])
            assertArrayEquals(original, input)
        }
    }

    @Test
    fun untaggedAudioGetsNewTagWithoutLosingAnyAudioBytes() {
        val out = ByteArrayOutputStream()
        Mp3MetadataCopy.rewrite(audio.inputStream(), out, changes)
        assertArrayEquals(audio, out.toByteArray().takeLast(audio.size).toByteArray())
        assertEquals(4.toByte(), out.toByteArray()[3])
    }

    @Test
    fun unsupportedFlagsAndShiftedChapterOffsetsAreRejectedBeforeWriting() {
        val unsupported = tag(4, byteArrayOf(), 64) + audio
        val chapter = tag(4, frame("CHAP", byteArrayOf(0))) + audio
        for (input in listOf(unsupported, chapter)) {
            val out = ByteArrayOutputStream()
            assertTrue(runCatching { Mp3MetadataCopy.rewrite(input.inputStream(), out, changes) }.isFailure)
            assertEquals(0, out.size())
        }
    }

    private fun tag(version: Int, body: ByteArray, flags: Int = 0): ByteArray = byteArrayOf(73, 68, 51, version.toByte(), 0, flags.toByte(), 0, 0, 0, body.size.toByte()) + body

    private fun frame(id: String, payload: ByteArray): ByteArray = id.toByteArray() + byteArrayOf(0, 0, 0, payload.size.toByte(), 0, 0) + payload
}
