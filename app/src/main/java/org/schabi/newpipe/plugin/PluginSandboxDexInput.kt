/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Reads a single raw DEX from a future read-only descriptor. The expected length and
 * digest must originate from the host's verified package, never from plugin code.
 * This does not verify a publisher signature or validate the full DEX structure.
 */
internal object PluginSandboxDexInput {
    const val MAX_BYTES = 8 * 1024 * 1024
    private const val HEADER_BYTES = 112
    private val versions = setOf("035", "037", "038", "039", "040")

    /** The caller owns the input and must enforce transport deadlines and descriptor ownership. */
    fun read(input: InputStream, expectedLength: Int, expectedSha256: ByteArray): ByteBuffer {
        require(expectedLength in HEADER_BYTES..MAX_BYTES)
        require(expectedSha256.size == 32)
        val digest = expectedSha256.copyOf()
        val bytes = ByteArray(expectedLength)
        var offset = 0
        while (offset < bytes.size) {
            val count = input.read(bytes, offset, bytes.size - offset)
            require(count >= 0) { "Truncated DEX" }
            if (count == 0) {
                val next = input.read()
                require(next >= 0) { "Truncated DEX" }
                bytes[offset++] = next.toByte()
            } else {
                offset += count
            }
        }
        require(input.read() == -1) { "Unexpected trailing DEX data" }
        require(MessageDigest.isEqual(digest, MessageDigest.getInstance("SHA-256").digest(bytes))) {
            "DEX digest mismatch"
        }
        require(
            bytes[0] == 'd'.code.toByte() && bytes[1] == 'e'.code.toByte() &&
                bytes[2] == 'x'.code.toByte() && bytes[3] == 10.toByte() &&
                bytes[7] == 0.toByte() && String(bytes, 4, 3, Charsets.US_ASCII) in versions
        ) { "Unsupported DEX header" }
        return ByteBuffer.wrap(bytes).asReadOnlyBuffer()
    }
}
