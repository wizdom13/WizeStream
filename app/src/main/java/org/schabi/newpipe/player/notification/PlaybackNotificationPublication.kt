/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.notification

import android.content.Intent
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * A notification key belongs to one publication, not to the long-lived media library session.
 * System UI may process a dismissal asynchronously after another player has been started.
 * Do not recycle that key or retarget its PendingIntents to the replacement notification.
 */
class PlaybackNotificationPublication {
    data class Publication(val id: Int, val ownerToken: String) {
        fun actionIntent(packageName: String, action: String): Intent = Intent(action)
            .setPackage(packageName)
            .putExtra(EXTRA_PUBLICATION, ownerToken)
    }

    var current: Publication? = null
        private set

    fun ensure(): Publication = current ?: Publication(
        allocateId(),
        UUID.randomUUID().toString()
    ).also { current = it }

    fun retire(): Publication? = current.also { current = null }

    // Existing in-app and media-session commands are not notification PendingIntents.
    // Only a publication-tagged command must match the current publication.
    fun accepts(intent: Intent): Boolean = !intent.hasExtra(EXTRA_PUBLICATION) ||
        current?.ownerToken?.let { it == intent.getStringExtra(EXTRA_PUBLICATION) } == true

    companion object {
        private const val EXTRA_PUBLICATION = "org.schabi.newpipe.player.NOTIFICATION_PUBLICATION"

        // Keep foreground playback publications separate from fixed download/service IDs.
        private const val FIRST_ID = 0x51000000
        private const val LAST_ID = 0x51ffffff
        private val nextId = AtomicInteger(FIRST_ID)

        // compareAndSet is available on API 23, unlike getAndUpdate.
        private fun allocateId(): Int {
            while (true) {
                val id = nextId.get()
                if (nextId.compareAndSet(id, if (id == LAST_ID) FIRST_ID else id + 1)) return id
            }
        }
    }
}
