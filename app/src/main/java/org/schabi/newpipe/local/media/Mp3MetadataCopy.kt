/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/** Rewrites selected ID3 text frames without decoding or changing the audio payload. */
internal object Mp3MetadataCopy {
    private const val MAX_TAG_BYTES = 8 * 1024 * 1024
    const val MAX_FIELD_LENGTH = 512

    data class Changes(
        val title: String,
        val artist: String,
        val album: String,
        val genre: String
    ) {
        fun frames(): Map<String, String> = linkedMapOf(
            "TIT2" to title,
            "TPE1" to artist,
            "TALB" to album,
            "TCON" to genre
        ).mapValues { (_, value) ->
            require(value.length <= MAX_FIELD_LENGTH && value.none { it.isISOControl() })
            value.trim()
        }.filterValues { it.isNotEmpty() }
    }

    fun rewrite(
        source: InputStream,
        destination: OutputStream,
        changes: Changes,
        checkActive: () -> Unit = {}
    ) {
        val replacements = changes.frames()
        require(replacements.isNotEmpty()) { "No metadata changes" }
        checkActive()
        val first = source.readExactly(10)
        val hasTag = first.copyOfRange(0, 3).contentEquals("ID3".toByteArray(Charsets.US_ASCII))
        val version: Int
        val oldTag: ByteArray
        val audioStart: ByteArray
        if (hasTag) {
            version = first[3].toInt() and 0xff
            require(version in 3..4 && first[4] == 0.toByte() && first[5] == 0.toByte()) {
                "Unsupported ID3 version or tag flags"
            }
            val size = decodeSize(first, 6, true)
            require(size <= MAX_TAG_BYTES) { "ID3 tag exceeds the editing limit" }
            oldTag = source.readExactly(size)
            audioStart = source.readExactly(4)
        } else {
            version = 4
            oldTag = byteArrayOf()
            audioStart = first
        }
        require(isLayerThreeHeader(audioStart)) { "Unsupported or invalid MP3 payload" }
        val body = ByteArrayOutputStream()
        var offset = 0
        var hasChapter = false
        while (offset < oldTag.size) {
            checkActive()
            if (oldTag[offset] == 0.toByte()) {
                require((offset until oldTag.size).all { oldTag[it] == 0.toByte() }) { "Invalid ID3 padding" }
                break
            }
            require(oldTag.size - offset >= 10) { "Truncated ID3 frame" }
            val id = String(oldTag, offset, 4, Charsets.US_ASCII)
            require(id.all { it in 'A'..'Z' || it in '0'..'9' }) { "Invalid ID3 frame identifier" }
            val size = decodeSize(oldTag, offset + 4, version == 4)
            require(size > 0 && size <= oldTag.size - offset - 10) { "Invalid ID3 frame size" }
            require(oldTag[offset + 8] == 0.toByte() && oldTag[offset + 9] == 0.toByte()) {
                "Unsupported ID3 frame flags"
            }
            if (id == "CHAP" || id == "CTOC" || id == "ASPI" || id == "SEEK" || id == "MLLT") {
                hasChapter = true
            }
            if (id !in replacements) body.write(oldTag, offset, 10 + size)
            offset += 10 + size
        }
        replacements.forEach { (id, value) ->
            val encoding = if (version == 3) 1 else 3
            val text = value.toByteArray(if (version == 3) Charsets.UTF_16 else Charsets.UTF_8)
            body.write(id.toByteArray(Charsets.US_ASCII))
            body.write(encodeSize(text.size + 1, version == 4))
            body.write(byteArrayOf(0, 0, encoding.toByte()))
            body.write(text)
        }
        val size = maxOf(oldTag.size, body.size())
        require(size <= MAX_TAG_BYTES) { "Edited ID3 tag exceeds the editing limit" }
        // Preserve audio byte offsets where metadata frames could reference them.
        require(!hasChapter || size == oldTag.size) { "Editing would shift chapter or seek offsets" }
        checkActive()
        destination.write(byteArrayOf(73, 68, 51, version.toByte(), 0, 0))
        destination.write(encodeSize(size, true))
        body.writeTo(destination)
        var padding = size - body.size()
        val buffer = ByteArray(64 * 1024)
        while (padding > 0) {
            checkActive()
            val count = minOf(buffer.size, padding)
            destination.write(buffer, 0, count)
            padding -= count
        }
        destination.write(audioStart)
        while (true) {
            checkActive()
            val count = source.read(buffer)
            if (count < 0) break
            if (count == 0) throw EOFException("Non-progressing MP3 stream")
            destination.write(buffer, 0, count)
        }
    }

    private fun InputStream.readExactly(size: Int): ByteArray {
        val result = ByteArray(size)
        var position = 0
        while (position < size) {
            val count = read(result, position, size - position)
            if (count < 0) throw EOFException("Truncated MP3")
            if (count == 0) throw EOFException("Non-progressing MP3 stream")
            position += count
        }
        return result
    }

    private fun decodeSize(bytes: ByteArray, offset: Int, syncSafe: Boolean): Int {
        var value = 0L
        for (i in offset until offset + 4) {
            val part = bytes[i].toInt() and 0xff
            require(!syncSafe || part < 128) { "Invalid ID3 synchsafe size" }
            value = (value shl if (syncSafe) 7 else 8) or part.toLong()
        }
        require(value <= MAX_TAG_BYTES) { "ID3 size exceeds the editing limit" }
        return value.toInt()
    }

    private fun encodeSize(value: Int, syncSafe: Boolean): ByteArray {
        val shift = if (syncSafe) 7 else 8
        val mask = if (syncSafe) 0x7f else 0xff
        return ByteArray(4) { i -> ((value shr ((3 - i) * shift)) and mask).toByte() }
    }

    private fun isLayerThreeHeader(bytes: ByteArray): Boolean {
        val second = bytes[1].toInt() and 0xff
        val third = bytes[2].toInt() and 0xff
        return bytes[0] == 0xff.toByte() && (second and 0xe0) == 0xe0 &&
            (second and 0x18) != 0x08 && (second and 6) == 2 &&
            (third and 0xf0) !in listOf(0, 0xf0) && (third and 12) != 12
    }
}
