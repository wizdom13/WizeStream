/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Private, single-owner serialization scratch buffer. Reading directly from the written prefix
 * avoids the second full byte-array allocation of ByteArrayOutputStream.toByteArray().
 * Never write again after opening the input, or expose this buffer to a cache consumer.
 */
internal class MemorySerializationBuffer : ByteArrayOutputStream() {
    private var reading = false

    @Synchronized
    override fun write(b: Int) {
        check(!reading)
        super.write(b)
    }

    @Synchronized
    override fun write(b: ByteArray, off: Int, len: Int) {
        check(!reading)
        super.write(b, off, len)
    }

    @Synchronized
    fun openInput(): InputStream {
        check(!reading)
        reading = true
        return ByteArrayInputStream(buf, 0, count)
    }
}
