/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import android.content.Context
import java.time.OffsetDateTime
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedLastUpdatedEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.exceptions.AccountTerminatedException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException

internal enum class FeedFailureReason(val label: Int) {
    TERMINATED(R.string.feed_attention_terminated),
    FAST(R.string.feed_attention_fast),
    UNAVAILABLE(R.string.feed_attention_unavailable),
    PARTIAL(R.string.feed_attention_partial),
    TEMPORARY(R.string.feed_attention_temporary);

    companion object {
        fun from(error: Throwable?, fast: Boolean): FeedFailureReason = when {
            fast -> FAST
            error is AccountTerminatedException -> TERMINATED
            error is ContentNotAvailableException || error is ContentNotSupportedException -> UNAVAILABLE
            else -> TEMPORARY
        }
    }
}

/**
 * Only an explicit failed update row in Room can flag a subscription. These optional
 * details enrich that row, never store URLs or raw errors, and are safe to lose.
 */
internal class FeedAttention(context: Context, profileId: String) {
    private val details = context.getSharedPreferences("feed_attention_$profileId", Context.MODE_PRIVATE)

    data class Detail(val reason: FeedFailureReason, val lastSuccess: OffsetDateTime?)

    fun read(id: Long, mode: Int): Detail {
        val saved = details.getString("$id:$mode", null).orEmpty()
        val reason = FeedFailureReason.entries.firstOrNull { it.name == saved.substringBefore('|') }
        val time = saved.substringAfter('|', "").takeIf { it.isNotBlank() }
        return Detail(
            reason ?: FeedFailureReason.TEMPORARY,
            time?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
        )
    }

    fun record(id: Long, mask: Int, reason: FeedFailureReason?, previous: List<FeedLastUpdatedEntity> = emptyList()) {
        val edit = details.edit()
        var changed = false
        for (mode in listOf(SubscriptionEntity.YOUTUBE_MODE_REGULAR, SubscriptionEntity.YOUTUBE_MODE_MUSIC)) {
            if (mask and mode == 0) continue
            val key = "$id:$mode"
            if (reason == null) {
                if (!details.contains(key)) continue
                edit.remove(key)
            } else {
                val row = previous.firstOrNull { it.youtubeModeMask == mode }
                val success = row?.let { it.lastUpdated ?: read(id, mode).lastSuccess }
                edit.putString(key, reason.name + "|" + (success?.toString() ?: ""))
            }
            changed = true
        }
        if (changed) edit.apply()
    }

    fun clear() = details.edit().clear().apply()
}
