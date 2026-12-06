/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.roundToInt

/** Normalize a user-selected image before storage. Call on a worker; the caller owns the input stream. */
internal object RadioArtworkNormalizer {
    const val MAX_INPUT_BYTES = 4 * 1024 * 1024
    const val MAX_OUTPUT_BYTES = 300 * 1024
    const val MAX_EDGE = 256
    private const val MAX_SOURCE_EDGE = 8192
    private const val MAX_SOURCE_PIXELS = 16L * 1024 * 1024

    @Throws(IOException::class)
    fun normalize(input: InputStream): ByteArray {
        val bytes = readBounded(input)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (bounds.outMimeType !in setOf("image/png", "image/jpeg", "image/webp") ||
            width !in 1..MAX_SOURCE_EDGE || height !in 1..MAX_SOURCE_EDGE ||
            width.toLong() * height > MAX_SOURCE_PIXELS
        ) {
            throw IOException("Unsupported radio artwork")
        }
        var sample = 1
        val longest = maxOf(width, height)
        while ((longest + sample - 1) / sample > MAX_EDGE * 2) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: throw IOException("Could not decode radio artwork")
        try {
            val edge = maxOf(decoded.width, decoded.height)
            if (edge > MAX_EDGE * 2) throw IOException("Unexpected decoded artwork size")
            val scale = minOf(1.0, MAX_EDGE.toDouble() / edge)
            val scaled = Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).roundToInt().coerceAtLeast(1),
                (decoded.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
            try {
                val output = ByteArrayOutputStream()
                if (!scaled.compress(Bitmap.CompressFormat.PNG, 100, output) || output.size() !in 1..MAX_OUTPUT_BYTES) {
                    throw IOException("Could not normalize radio artwork")
                }
                return output.toByteArray()
            } finally {
                if (scaled !== decoded) scaled.recycle()
            }
        } finally {
            decoded.recycle()
        }
    }

    private fun readBounded(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size, MAX_INPUT_BYTES - output.size() + 1))
            if (count < 0) break
            if (count == 0) throw IOException("Artwork input made no progress")
            if (count > MAX_INPUT_BYTES - output.size()) throw IOException("Radio artwork is too large")
            output.write(buffer, 0, count)
        }
        if (output.size() == 0) throw IOException("Empty radio artwork")
        return output.toByteArray()
    }
}
