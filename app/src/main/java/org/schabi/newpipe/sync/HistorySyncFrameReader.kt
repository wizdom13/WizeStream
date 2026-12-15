/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.sync

import io.netty.buffer.ByteBuf

/** Preserves History Sync's protocol-specific failures while sharing bounded frame assembly. */
internal class HistorySyncFrameReader(maxFrameBytes: Int) {
    private val reader = SyncFrameReader(
        maxFrameBytes,
        { HistorySyncException("The history synchronization message has an invalid length") },
        { HistorySyncException("The history synchronization stream sent an unexpected extra message") }
    )

    fun accept(message: ByteBuf): ByteArray? = reader.accept(message)

    fun discard() = reader.discard()
}
