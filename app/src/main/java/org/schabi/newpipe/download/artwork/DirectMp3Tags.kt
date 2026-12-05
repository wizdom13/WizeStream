/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download.artwork

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import org.schabi.newpipe.download.OfflineSourceFields
import org.schabi.newpipe.extractor.stream.ProviderMusicMetadata
import org.schabi.newpipe.extractor.stream.StreamInfo

/** Fill absent ID3v2 text fields only. Never replace a provider's existing tag or audio data. */
internal object DirectMp3Tags {
    private const val MAX_TAG_BYTES = 16 * 1024 * 1024
    private const val MAX_FRAMES = 4096
    const val MAX_ADDED_BYTES = 8192L
    private val allowed = setOf("TIT2", "TPE1", "TALB", "TCON", "TRCK")
    private val offsetFrames = setOf("CHAP", "CTOC", "ASPI", "SEEK", "MLLT", "RBUF", "POSS")

    fun requested(info: StreamInfo): LinkedHashMap<String, String> {
        val music = ProviderMusicMetadata.forStream(info) ?: return linkedMapOf()
        return linkedMapOf(
            "TIT2" to OfflineSourceFields.normalize(info.name),
            "TPE1" to music.artist,
            "TALB" to music.album,
            "TCON" to music.genre,
            "TRCK" to music.trackNumber.takeIf { it > 0 }?.toString()
        ).mapNotNull { (id, value) -> value?.let { id to it } }.toMap(linkedMapOf())
    }

    private data class Plan(val version: Int, val oldBodySize: Int, val hasHeader: Boolean, val missing: Map<String, String>)

    private class FileSource(private val input: RandomAccessFile) : AudioArtworkTags.Source {
        override val length: Long get() = input.length()
        override fun read(position: Long, size: Int): ByteArray = ByteArray(size).also {
            input.seek(position)
            input.readFully(it)
        }
    }

    fun needsUpdate(source: AudioArtworkTags.Source, fields: Map<String, String>): Boolean = plan(source, fields)?.missing?.isNotEmpty() == true

    /** The output is a private staging file, never the mission's destination. */
    fun fillMissing(input: File, output: File, fields: Map<String, String>, cancelled: () -> Boolean): Boolean {
        require(input.canonicalFile != output.canonicalFile)
        checkActive(cancelled)
        return RandomAccessFile(input, "r").use { file ->
            val source = FileSource(file)
            val plan = plan(source, fields) ?: return false
            if (plan.missing.isEmpty()) return false
            val added = ByteArrayOutputStream().apply {
                plan.missing.forEach { (id, value) ->
                    val encoding = if (plan.version == 3) 1 else 3
                    val bytes = value.toByteArray(if (plan.version == 3) Charsets.UTF_16 else Charsets.UTF_8)
                    write(id.toByteArray(Charsets.US_ASCII))
                    write(encodeSize(bytes.size + 1, plan.version == 4))
                    write(byteArrayOf(0, 0, encoding.toByte()))
                    write(bytes)
                }
            }.toByteArray()
            require(added.size <= MAX_ADDED_BYTES && plan.oldBodySize <= MAX_TAG_BYTES - added.size)
            val start = if (plan.hasHeader) 10L else 0L
            val expectedLength = source.length - start + 10 + added.size
            checkActive(cancelled)
            FileOutputStream(output).use { target ->
                target.write(byteArrayOf(73, 68, 51, plan.version.toByte(), 0, 0))
                target.write(encodeSize(plan.oldBodySize + added.size, true))
                target.write(added)
                file.seek(start)
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    checkActive(cancelled)
                    val count = file.read(buffer)
                    if (count < 0) break
                    require(count > 0)
                    target.write(buffer, 0, count)
                }
                target.fd.sync()
            }
            checkActive(cancelled)
            // Read back the exact new frames and confirm the output layout before publication.
            RandomAccessFile(output, "r").use { written ->
                val result = FileSource(written)
                require(result.length == expectedLength)
                require(result.read(10, added.size).contentEquals(added))
                require(plan(result, fields)?.missing?.isEmpty() == true)
            }
            true
        }
    }

    private fun plan(source: AudioArtworkTags.Source, requested: Map<String, String>): Plan? {
        val fields = requested.filter { (id, value) ->
            id in allowed && value.isNotBlank() && value.length <= 512 && value.none(Char::isISOControl)
        }
        if (fields.isEmpty() || source.length < 10) return null
        // Do not supersede legacy tags that may be the only embedded source of these fields.
        if (source.length >= 128 && ascii(source.read(source.length - 128, 3)) == "TAG") return null
        if (source.length >= 32 && ascii(source.read(source.length - 32, 8)) == "APETAGEX") return null
        val header = source.read(0, 10)
        if (ascii(header.copyOfRange(0, 3)) != "ID3") {
            if (!isLayerThree(header)) return null
            return Plan(4, 0, false, fields)
        }
        val version = header[3].toInt() and 255
        // Refuse extended headers, unsynchronization, footers and unsupported versions.
        if (version !in 3..4 || header[4] != 0.toByte() || header[5] != 0.toByte()) return null
        val size = decodeSize(header, 6, true) ?: return null
        val end = 10L + size
        if (end > source.length - 4 || !isLayerThree(source.read(end, 4))) return null
        val existing = hashSetOf<String>()
        var position = 10L
        var frames = 0
        while (position < end) {
            if (frames >= MAX_FRAMES) return null
            val first = source.read(position, 1)[0]
            if (first == 0.toByte()) {
                // Padding must not conceal malformed or additional frames.
                var padding = position
                while (padding < end) {
                    val count = minOf(8192L, end - padding).toInt()
                    if (source.read(padding, count).any { it != 0.toByte() }) return null
                    padding += count
                }
                break
            }
            if (end - position < 10) return null
            val frame = source.read(position, 10)
            val id = ascii(frame.copyOfRange(0, 4))
            if (id.any { it !in 'A'..'Z' && it !in '0'..'9' } || id in offsetFrames) return null
            val length = decodeSize(frame, 4, version == 4) ?: return null
            if (length <= 0 || length > end - position - 10) return null
            existing += id
            frames++
            position += 10 + length
        }
        return Plan(version, size, true, fields.filterKeys { it !in existing })
    }

    private fun decodeSize(bytes: ByteArray, offset: Int, synchsafe: Boolean): Int? {
        var value = 0L
        for (index in offset until offset + 4) {
            val part = bytes[index].toInt() and 255
            if (synchsafe && part >= 128) return null
            value = (value shl if (synchsafe) 7 else 8) or part.toLong()
        }
        return value.takeIf { it <= MAX_TAG_BYTES }?.toInt()
    }

    private fun encodeSize(value: Int, synchsafe: Boolean): ByteArray {
        val shift = if (synchsafe) 7 else 8
        val mask = if (synchsafe) 127 else 255
        return ByteArray(4) { index -> ((value shr ((3 - index) * shift)) and mask).toByte() }
    }

    private fun ascii(bytes: ByteArray): String = String(bytes, Charsets.US_ASCII)

    private fun isLayerThree(bytes: ByteArray): Boolean {
        val second = bytes[1].toInt() and 255
        val third = bytes[2].toInt() and 255
        return bytes[0] == 0xff.toByte() && (second and 0xe0) == 0xe0 &&
            (second and 0x18) != 0x08 && (second and 6) == 2 &&
            (third and 0xf0) !in listOf(0, 0xf0) && (third and 12) != 12
    }

    private fun checkActive(cancelled: () -> Boolean) {
        if (cancelled()) throw InterruptedIOException()
    }
}
