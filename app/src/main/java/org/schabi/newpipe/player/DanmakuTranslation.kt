/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.content.Context
import android.os.SystemClock
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.bulletComments.BulletCommentsInfoItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.CommentTranslationProvider
import org.schabi.newpipe.util.RealtimeTranslationSession

/** One owner for translated bullet-comment display; original items are never mutated. */
internal class DanmakuTranslation(
    private val enabled: () -> Boolean,
    private val profile: () -> String,
    private val now: () -> Long,
    private val session: RealtimeTranslationSession
) : AutoCloseable {
    constructor(context: Context) : this(
        {
            CommentTranslationProvider.isAvailableOnPlatform() &&
                PreferenceManager.getDefaultSharedPreferences(context).getBoolean(
                    context.getString(R.string.danmaku_realtime_translation_key),
                    false
                )
        },
        { ProfileManager.getActiveProfileId(context) },
        SystemClock::elapsedRealtime,
        RealtimeTranslationSession.create(context, Runnable {})
    )

    private data class LiveItem(val item: BulletCommentsInfoItem, val deadline: Long)

    private val livePending = ArrayDeque<LiveItem>()
    private var activeProfile: String? = null
    private var active = false

    private fun updateEnabled(): Boolean {
        val next = enabled()
        val nextProfile = if (next) profile() else null
        if (next != active || nextProfile != activeProfile) {
            reset()
            active = next
            activeProfile = nextProfile
        }
        return active
    }

    fun prefetch(items: List<BulletCommentsInfoItem>, index: Int, positionMs: Long, speed: Float) {
        if (!updateEnabled() || !speed.isFinite() || speed <= 0f) return
        val time = now()
        for (i in index until minOf(items.size, index + MAX_LOOKAHEAD)) {
            val item = items[i]
            val mediaTime = item.duration?.toMillis() ?: continue
            val remaining = ((mediaTime - positionMs) / speed).toLong()
            if (remaining > LOOKAHEAD_MS) break
            if (remaining > 0) item.commentText?.let { session.offer(it, time + remaining) }
        }
    }

    /** Live comments wait at most one second, in arrival order; overflow draws originals promptly. */
    fun liveMessages(items: List<BulletCommentsInfoItem>): List<BulletCommentsInfoItem> {
        if (!updateEnabled()) return items
        val ready = ArrayList<BulletCommentsInfoItem>()
        val time = now()
        for (item in items) {
            val text = item.commentText
            if (text.isNullOrBlank()) continue
            val deadline = time + LIVE_WAIT_MS
            session.offer(text, deadline)
            livePending.addLast(LiveItem(item, deadline))
            if (livePending.size > MAX_LIVE_PENDING) ready.add(livePending.removeFirst().item)
        }
        while (livePending.isNotEmpty()) {
            val next = livePending.first()
            val text = next.item.commentText.orEmpty()
            if (time < next.deadline && session.displayText(text) == text) break
            ready.add(livePending.removeFirst().item)
        }
        return ready
    }

    fun displayText(text: String): String = if (active) session.displayText(text) else text

    fun reset() {
        livePending.clear()
        session.reset()
    }

    override fun close() {
        active = false
        livePending.clear()
        session.close()
    }

    companion object {
        private const val MAX_LOOKAHEAD = 16
        private const val LOOKAHEAD_MS = 2500L
        private const val LIVE_WAIT_MS = 1000L
        private const val MAX_LIVE_PENDING = 16
    }
}
