/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import android.media.AudioFormat
import android.media.MediaFormat
import java.io.IOException
import java.io.OutputStream

/** Validate the decoder output before either LAME backend can consume or truncate it. */
internal class Mp3PcmInput {
    private var frameBytes = 0
    private var receivedAudio = false

    @Throws(IOException::class)
    fun createEncoder(format: MediaFormat, bitrate: Int, output: OutputStream, allowNative: Boolean): Mp3PcmEncoder {
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }
        configure(channels, encoding)
        return Mp3PcmEncoders.create(format.getInteger(MediaFormat.KEY_SAMPLE_RATE), channels, bitrate, output, allowNative)
    }

    fun configure(channels: Int, encoding: Int) {
        if (channels !in 1..2) throw IOException("MP3 output requires mono or stereo PCM")
        if (encoding != AudioFormat.ENCODING_PCM_16BIT) throw IOException("Unsupported decoder PCM encoding: $encoding")
        frameBytes = 2 * channels
    }

    @Throws(IOException::class)
    fun accept(bytes: Int) {
        if (frameBytes == 0 || bytes <= 0 || bytes % frameBytes != 0) throw IOException("Incomplete decoded PCM frame")
        receivedAudio = true
    }

    @Throws(IOException::class)
    fun requireAudio() {
        if (!receivedAudio) throw IOException("Audio decoder produced no PCM output")
    }
}
