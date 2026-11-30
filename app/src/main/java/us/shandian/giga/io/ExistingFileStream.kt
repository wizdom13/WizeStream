/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package us.shandian.giga.io

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import org.schabi.newpipe.streams.io.SharpStream

/** Opens without CREATE or TRUNCATE so a cancelled pending open cannot recreate its destination. */
internal class ExistingFileStream(path: Path) : SharpStream() {
    private val channel = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE)

    override fun read(): Int {
        val byte = ByteArray(1)
        return if (read(byte) < 0) -1 else byte[0].toInt() and 0xff
    }

    override fun read(buffer: ByteArray): Int = read(buffer, 0, buffer.size)

    override fun read(buffer: ByteArray, offset: Int, count: Int): Int = channel.read(ByteBuffer.wrap(buffer, offset, count))

    override fun skip(amount: Long): Long {
        val before = channel.position()
        channel.position(minOf(channel.size(), before + amount.coerceAtLeast(0)))
        return channel.position() - before
    }

    override fun available(): Long = (channel.size() - channel.position()).coerceAtLeast(0)

    override fun rewind() = seek(0)

    override fun close() = channel.close()

    override fun isClosed(): Boolean = !channel.isOpen

    override fun canRewind(): Boolean = true

    override fun canRead(): Boolean = true

    override fun canWrite(): Boolean = true

    override fun canSetLength(): Boolean = true

    override fun canSeek(): Boolean = true

    override fun write(value: Byte) = write(byteArrayOf(value))

    override fun write(buffer: ByteArray) = write(buffer, 0, buffer.size)

    override fun write(buffer: ByteArray, offset: Int, count: Int) {
        val bytes = ByteBuffer.wrap(buffer, offset, count)
        while (bytes.hasRemaining()) channel.write(bytes)
    }

    override fun flush() = channel.force(false)

    override fun setLength(length: Long) {
        channel.truncate(length)
    }

    override fun seek(offset: Long) {
        channel.position(offset)
    }

    override fun length(): Long = channel.size()
}
