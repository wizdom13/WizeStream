/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.ObjectOutputStream
import java.io.Serializable
import org.schabi.newpipe.player.playqueue.LazyQueueItems

/** Publish only a complete state graph, retaining the existing serialized format. */
internal object StateCacheFile {
    @JvmStatic
    fun write(target: File, value: Serializable) {
        val directory = requireNotNull(target.parentFile)
        val temporary = File.createTempFile(".state-", ".tmp", directory)
        try {
            FileOutputStream(temporary).use { file ->
                ObjectOutputStream(BufferedOutputStream(file)).use { output ->
                    LazyQueueItems.writeForStateCache(output, value)
                }
            }
            // Both paths reside in the same directory. Do not delete the target
            // before publishing; a failed serialization must leave it intact.
            if (!temporary.renameTo(target)) {
                throw IOException("Could not publish saved state")
            }
        } finally {
            temporary.delete()
        }
    }
}
