/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import org.schabi.newpipe.BuildConfig

internal interface Mp3PcmEncoder : Closeable {
    @Throws(IOException::class)
    fun encode(pcm: ByteBuffer)

    @Throws(IOException::class)
    fun finish()
}

internal class NativeMp3EncodingException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Choose an encoder before any PCM is written. Do not silently mix backends mid-stream. */
internal object Mp3PcmEncoders {
    @JvmStatic
    fun create(rate: Int, channels: Int, bitrate: Int, output: OutputStream, allowNative: Boolean): Mp3PcmEncoder {
        if (allowNative && BuildConfig.NATIVE_MP3_CANDIDATE) {
            try {
                return NativeLamePcmEncoder(rate, channels, bitrate, output)
            } catch (_: NativeMp3EncodingException) {
                // No PCM has been written yet; Java can safely encode the entire stream.
            }
        }
        return JavaLamePcmEncoder(rate, channels, bitrate, output)
    }
}
