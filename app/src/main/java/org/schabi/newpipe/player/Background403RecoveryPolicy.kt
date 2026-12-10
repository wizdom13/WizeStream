/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

/** A small second tier for an actively requested background VOD after quick URL retries fail. */
internal class Background403RecoveryPolicy {
    data class Attempt(val number: Int, val delayMillis: Long)

    private var key: String? = null
    private var attempts = 0
    private var lastAttemptAt = 0L

    fun acquire(itemKey: String, nowMillis: Long): Attempt? {
        if (key != itemKey || nowMillis < lastAttemptAt ||
            nowMillis - lastAttemptAt >= RESET_AFTER_MILLIS
        ) {
            reset()
        }
        key = itemKey
        if (attempts >= DELAYS.size) return null
        lastAttemptAt = nowMillis
        val attempt = Attempt(attempts + 1, DELAYS[attempts])
        attempts++
        return attempt
    }

    fun reset() {
        key = null
        attempts = 0
        lastAttemptAt = 0L
    }

    companion object {
        private val DELAYS = longArrayOf(10_000L, 30_000L)
        private const val RESET_AFTER_MILLIS = 600_000L

        fun eligible(
            status: Int?,
            youtube: Boolean,
            backgroundAudio: Boolean,
            vod: Boolean,
            playRequested: Boolean,
            networkAllowed: Boolean
        ): Boolean = status == 403 && youtube && backgroundAudio && vod && playRequested && networkAllowed
    }
}
