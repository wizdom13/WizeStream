/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download.artwork

import java.io.File
import java.io.InterruptedIOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DirectMp3TagsTest {
    @get:Rule val temporary = TemporaryFolder()
    private val audio = byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte(), 0x64) + ByteArray(300)
    private val fields = linkedMapOf("TIT2" to "Source title", "TALB" to "Release", "TRCK" to "5")

    @Test
    fun fillsAbsentTagsAndPreservesEveryExistingByteAfterTheHeader() {
        for (version in 3..4) {
            val original = tag(
                version,
                frame("TIT2", byteArrayOf(0) + "Embedded title".toByteArray()) +
                    frame("APIC", byteArrayOf(0, 1, 2, 3))
            ) + audio
            val input = File(temporary.root, "original-$version.mp3").apply { writeBytes(original) }
            val output = File(temporary.root, "tagged-$version.mp3")
            assertTrue(DirectMp3Tags.fillMissing(input, output, fields) { false })
            val bytes = output.readBytes()
            assertEquals(version, bytes[3].toInt())
            assertArrayEquals(original.copyOfRange(10, original.size), bytes.takeLast(original.size - 10).toByteArray())
            assertArrayEquals(original, input.readBytes())
            assertFalse(DirectMp3Tags.fillMissing(output, File(temporary.root, "again-$version.mp3"), fields) { false })
        }
    }

    @Test
    fun untaggedAudioCanReceiveMissingFrames() {
        val input = File(temporary.root, "audio.mp3").apply { writeBytes(audio) }
        val output = File(temporary.root, "new.mp3")
        assertTrue(DirectMp3Tags.fillMissing(input, output, fields) { false })
        assertEquals(4, output.readBytes()[3].toInt())
        assertArrayEquals(audio, output.readBytes().takeLast(audio.size).toByteArray())
    }

    @Test
    fun unsupportedOrLegacyTagsAndOffsetFramesAreNeverRewritten() {
        val legacy = ByteArray(128).apply { "TAG".toByteArray().copyInto(this) }
        val inputs = listOf(
            tag(4, byteArrayOf(), 64) + audio,
            tag(4, frame("CHAP", byteArrayOf(0))) + audio,
            audio + legacy,
            tag(4, byteArrayOf(0, 1)) + audio
        )
        inputs.forEachIndexed { index, bytes ->
            val input = File(temporary.root, "unsupported-$index.mp3").apply { writeBytes(bytes) }
            val output = File(temporary.root, "rejected-$index.mp3")
            assertFalse(DirectMp3Tags.fillMissing(input, output, fields) { false })
            assertFalse(output.exists())
            assertArrayEquals(bytes, input.readBytes())
        }
    }

    @Test
    fun cancellationCannotModifyTheOriginal() {
        val input = File(temporary.root, "cancel.mp3").apply { writeBytes(audio) }
        val output = File(temporary.root, "cancelled.mp3")
        assertThrows(InterruptedIOException::class.java) {
            DirectMp3Tags.fillMissing(input, output, fields) { true }
        }
        assertArrayEquals(audio, input.readBytes())
        assertFalse(output.exists())
    }

    private fun tag(version: Int, body: ByteArray, flags: Int = 0): ByteArray = byteArrayOf(
        73, 68, 51, version.toByte(), 0, flags.toByte(), 0, 0, 0, body.size.toByte()
    ) + body

    private fun frame(id: String, bytes: ByteArray): ByteArray = id.toByteArray() +
        byteArrayOf(0, 0, 0, bytes.size.toByte(), 0, 0) + bytes
}
