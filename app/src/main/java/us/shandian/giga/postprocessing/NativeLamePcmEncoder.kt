/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import androidx.annotation.Keep
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One native handle belongs to one serial conversion and is never persisted in a mission. */
@Keep
internal class NativeLamePcmEncoder(
    rate: Int,
    private val channels: Int,
    bitrate: Int,
    private val output: OutputStream
) : Mp3PcmEncoder {
    private var handle = 0L
    private val pcm: ShortArray
    private val encoded = ByteArray(4096 * 5 / 4 + 7200)
    private var finished = false

    init {
        require(channels in 1..2)
        pcm = ShortArray(4096 * channels)
        if (!libraryAvailable) throw NativeMp3EncodingException("Native MP3 library unavailable")
        handle = nativeCall { nativeCreate(rate, channels, bitrate) }
        if (handle == 0L) throw NativeMp3EncodingException("Native MP3 initialization failed")
    }

    override fun encode(pcm: ByteBuffer) {
        check(handle != 0L && !finished)
        if (pcm.remaining() % (2 * channels) != 0) throw NativeMp3EncodingException("Incomplete PCM frame")
        val reader = NativePcmBuffer(pcm, channels)
        while (reader.hasRemaining()) {
            val frames = reader.readInto(this.pcm)
            write(nativeCall { nativeEncode(handle, this.pcm, frames, channels, encoded) })
        }
    }

    override fun finish() {
        check(handle != 0L && !finished)
        finished = true
        write(nativeCall { nativeFinish(handle, encoded) })
        output.flush()
    }

    private fun write(count: Int) {
        if (count !in 0..encoded.size) throw NativeMp3EncodingException("Native MP3 encoding failed: $count")
        output.write(encoded, 0, count)
    }

    override fun close() {
        val owned = handle
        handle = 0
        if (owned != 0L) nativeClose(owned)
    }

    private inline fun <T> nativeCall(action: () -> T): T = try {
        action()
    } catch (error: LinkageError) {
        throw NativeMp3EncodingException("Native MP3 entry point unavailable", error)
    }

    private external fun nativeCreate(rate: Int, channels: Int, bitrate: Int): Long
    private external fun nativeEncode(handle: Long, pcm: ShortArray, frames: Int, channels: Int, output: ByteArray): Int
    private external fun nativeFinish(handle: Long, output: ByteArray): Int
    private external fun nativeClose(handle: Long)

    private companion object {
        val libraryAvailable: Boolean by lazy {
            try {
                System.loadLibrary("wizestream_mp3")
                true
            } catch (_: LinkageError) {
                false
            } catch (_: SecurityException) {
                false
            }
        }
    }
}

/** Bulk-copy interleaved PCM into the existing JNI input array, retaining the caller position. */
internal class NativePcmBuffer(private val source: ByteBuffer, private val channels: Int) {
    private val samples = source.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()

    init {
        require(channels in 1..2 && source.remaining() % (2 * channels) == 0)
    }

    fun hasRemaining(): Boolean = samples.hasRemaining()

    fun readInto(destination: ShortArray): Int {
        require(destination.size >= channels)
        val frames = minOf(destination.size / channels, samples.remaining() / channels)
        val count = frames * channels
        samples.get(destination, 0, count)
        source.position(source.position() + count * 2)
        return frames
    }
}
