/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download.artwork

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream

/** Preserve compatible files; convert a bounded WebP bitmap to a lossless, tag-compatible PNG. */
internal object DownloadArtworkImageDecoder {
    // Conversion needs a full ARGB bitmap. The larger JPEG/PNG limit only decodes a small sample.
    private const val MAX_CONVERSION_PIXELS = 4_000_000L

    fun decode(bytes: ByteArray, responseMime: String?, cancelled: () -> Boolean): AudioArtwork? {
        if (cancelled()) return null
        if (bytes.isEmpty()) {
            DownloadArtworkDiagnostics.report("thumbnail_body_empty")
            return null
        }
        if (bytes.size > AudioArtwork.MAX_BYTES) {
            DownloadArtworkDiagnostics.report("thumbnail_exceeds_byte_limit")
            return null
        }
        if (bytes.size >= 3 && bytes[0].toInt() and 255 == 255 && bytes[1].toInt() and 255 == 216 && bytes[2].toInt() and 255 == 255) {
            return AudioArtwork(bytes, "image/jpeg")
        }
        if (bytes.size >= 8 && bytes.copyOfRange(0, 8).contentEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))) {
            return AudioArtwork(bytes, "image/png")
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outMimeType != "image/webp") {
            DownloadArtworkDiagnostics.reportImage("thumbnail_format_unsupported", bounds.outMimeType, responseMime)
            return null
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth.toLong() * bounds.outHeight > MAX_CONVERSION_PIXELS) {
            DownloadArtworkDiagnostics.reportImage("thumbnail_conversion_exceeds_pixel_limit", bounds.outMimeType, responseMime)
            return null
        }
        if (cancelled()) return null
        val bitmap = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: run {
            DownloadArtworkDiagnostics.reportImage("thumbnail_conversion_decode_failed", bounds.outMimeType, responseMime)
            return null
        }
        val output = BoundedImageOutput(cancelled)
        try {
            if (cancelled()) return null
            if (bitmap.width != bounds.outWidth || bitmap.height != bounds.outHeight) {
                DownloadArtworkDiagnostics.reportImage("thumbnail_conversion_dimensions_changed", bounds.outMimeType, responseMime)
                return null
            }
            val encoded = bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            if (cancelled()) return null
            if (output.exceededLimit) {
                DownloadArtworkDiagnostics.reportImage("thumbnail_conversion_exceeds_byte_limit", bounds.outMimeType, responseMime)
                return null
            }
            if (!encoded) {
                DownloadArtworkDiagnostics.reportImage("thumbnail_conversion_failed", bounds.outMimeType, responseMime)
                return null
            }
            return AudioArtwork(output.toByteArray(), "image/png")
        } catch (_: InterruptedIOException) {
            return null
        } catch (error: Exception) {
            if (!cancelled()) {
                DownloadArtworkDiagnostics.reportImage(
                    if (output.exceededLimit) "thumbnail_conversion_exceeds_byte_limit" else "thumbnail_conversion_failed",
                    bounds.outMimeType,
                    responseMime,
                    error
                )
            }
            return null
        } finally {
            bitmap.recycle()
        }
    }

    private class BoundedImageOutput(private val cancelled: () -> Boolean) : OutputStream() {
        private val output = ByteArrayOutputStream()
        var exceededLimit = false
            private set

        override fun write(value: Int) {
            checkCapacity(1)
            output.write(value)
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            checkCapacity(length)
            output.write(bytes, offset, length)
        }

        private fun checkCapacity(length: Int) {
            if (cancelled()) throw InterruptedIOException()
            if (length > AudioArtwork.MAX_BYTES - output.size()) {
                exceededLimit = true
                throw IOException("Converted artwork exceeds the byte limit")
            }
        }

        fun toByteArray(): ByteArray = output.toByteArray()
    }
}
