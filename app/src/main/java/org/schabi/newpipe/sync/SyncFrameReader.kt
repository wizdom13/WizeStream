/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.sync

import io.netty.buffer.ByteBuf
import java.nio.ByteBuffer

/** Receives one bounded length-prefixed message without repeatedly copying accumulated data. */
internal class SyncFrameReader(
    private val maxFrameBytes: Int,
    private val invalidLength: () -> Exception,
    private val unexpectedMessage: () -> Exception
) {
    private val header = ByteArray(Int.SIZE_BYTES)
    private var headerBytes = 0
    private var frameLength = 0
    private var payload = ByteArray(0)
    private var payloadBytes = 0
    private var terminal = false

    fun accept(message: ByteBuf): ByteArray? {
        if (!message.isReadable) return null
        if (terminal) reject(unexpectedMessage())

        if (headerBytes < header.size) {
            val count = minOf(header.size - headerBytes, message.readableBytes())
            message.readBytes(header, headerBytes, count)
            headerBytes += count
            if (headerBytes < header.size) return null
            frameLength = ByteBuffer.wrap(header).int
            if (frameLength !in 1..maxFrameBytes) {
                reject(invalidLength())
            }
        }

        val count = message.readableBytes()
        if (count > frameLength - payloadBytes) {
            reject(unexpectedMessage())
        }
        if (count == 0) return null

        val required = payloadBytes + count
        if (required > payload.size) {
            // Grow only in response to received data, and never beyond the validated frame size.
            val capacity = maxOf(required, minOf(frameLength, maxOf(4096, payload.size * 2)))
            payload = payload.copyOf(capacity)
        }
        message.readBytes(payload, payloadBytes, count)
        payloadBytes = required
        if (payloadBytes < frameLength) return null

        val completed = payload
        discard()
        return completed
    }

    fun discard() {
        terminal = true
        payload = ByteArray(0)
        payloadBytes = 0
    }

    private fun reject(error: Exception): Nothing {
        discard()
        throw error
    }
}
