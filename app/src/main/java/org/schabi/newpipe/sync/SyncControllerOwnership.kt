/* SPDX-License-Identifier: GPL-3.0-or-later */
@file:Suppress("NewApi")

package org.schabi.newpipe.sync

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * The caller owns a controller only after a successful wait. If dialing takes too long
 * or is interrupted, a later completion must not leave an orphaned protocol stream.
 * Do not cancel the shared future: the late controller is needed to close its stream.
 */
internal fun <T : Any> awaitSyncController(
    future: CompletableFuture<T>,
    timeoutSeconds: Long,
    close: (T) -> Unit
): T {
    try {
        return future.get(timeoutSeconds, TimeUnit.SECONDS)
    } catch (error: Exception) {
        future.whenComplete { controller, _ ->
            if (controller != null) {
                runCatching { close(controller) }
            }
        }
        if (error is InterruptedException) Thread.currentThread().interrupt()
        throw error
    }
}
