/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer

/** Wall-clock stage measurements for one serial conversion; no media identifiers are retained. */
internal class Mp3ConversionTimings(private val now: () -> Long = System::nanoTime) {
    private var codecNanos = 0L
    private var encodeNanos = 0L
    private var outputNanos = 0L
    private var finalizeNanos = 0L
    private var backend = "unknown"

    fun start(): Long = now()

    fun recordCodec(started: Long) {
        codecNanos += elapsed(started)
    }

    @Throws(IOException::class)
    fun encode(encoder: Mp3PcmEncoder, pcm: ByteBuffer) {
        measureEncoding { encoder.encode(pcm) }
    }

    @Throws(IOException::class)
    fun finish(encoder: Mp3PcmEncoder) {
        measureFinalization { encoder.finish() }
        backend = if (encoder is NativeLamePcmEncoder) "native" else "java"
    }

    fun completedBackend(): String = backend

    internal fun measureEncoding(operation: () -> Unit) {
        val started = start()
        val outputBefore = outputNanos
        try {
            operation()
        } finally {
            encodeNanos += (elapsed(started) - (outputNanos - outputBefore)).coerceAtLeast(0)
        }
    }

    internal fun measureFinalization(operation: () -> Unit) {
        val started = start()
        val outputBefore = outputNanos
        try {
            operation()
        } finally {
            finalizeNanos += (elapsed(started) - (outputNanos - outputBefore)).coerceAtLeast(0)
        }
    }

    fun trackOutput(delegate: OutputStream): OutputStream = object : OutputStream() {
        override fun write(value: Int) = measureOutput { delegate.write(value) }
        override fun write(bytes: ByteArray, offset: Int, length: Int) = measureOutput { delegate.write(bytes, offset, length) }
        override fun flush() = measureOutput { delegate.flush() }
        override fun close() = measureOutput { delegate.close() }
    }

    private inline fun measureOutput(operation: () -> Unit) {
        val started = start()
        try {
            operation()
        } finally {
            outputNanos += elapsed(started)
        }
    }

    fun summary(): String {
        return "codecAndInput=${codecNanos / 1_000_000}, encode=${encodeNanos / 1_000_000}, " +
            "tempOutput=${outputNanos / 1_000_000}, encoderFinish=${finalizeNanos / 1_000_000}"
    }

    private fun elapsed(started: Long): Long = (now() - started).coerceAtLeast(0)
}
