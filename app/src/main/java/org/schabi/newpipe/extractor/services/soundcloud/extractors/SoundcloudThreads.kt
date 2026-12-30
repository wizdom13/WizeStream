/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.soundcloud.extractors

import com.grack.nanojson.JsonObject
import java.util.Locale
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.comments.CommentsInfoItemsCollector

/** The public threaded response is flat. Keep unknown and orphaned comments visible. */
object SoundcloudThreads {
    private val recipient = Regex("^@([a-zA-Z0-9_-]+)(?:[:\\s]|$)")

    /** Reuse the replies screen and its filters without a second comments download. */
    class Replies(private val rows: List<CommentsInfoItem>, private val offset: Int = 0) : Page(listOf("soundcloud-replies")) {
        fun read(): InfoItemsPage<CommentsInfoItem> {
            val end = minOf(offset + 20, rows.size)
            return InfoItemsPage(rows.subList(offset, end), if (end < rows.size) Replies(rows, end) else null, emptyList())
        }
    }

    @JvmStatic
    fun collect(serviceId: Int, track: String, result: JsonObject, page: Page): InfoItemsPage<CommentsInfoItem> {
        val collector = CommentsInfoItemsCollector(serviceId)
        val roots = mutableListOf<CommentsInfoItem>()
        val seen = page.ids.orEmpty().toMutableSet()
        val participants = mutableSetOf<String>()
        var root: JsonObject? = null
        var replies = mutableListOf<CommentsInfoItem>()
        fun finish() {
            if (replies.isEmpty()) return
            roots.last().replyCount = replies.size
            roots.last().replies = Replies(replies)
            replies = mutableListOf()
        }
        for (row in result.getArray("collection").filterIsInstance<JsonObject>()) {
            val id = row.getLong("id")
            if (id <= 0 || !seen.add(id.toString())) continue
            val before = collector.items.size
            collector.commit(SoundcloudCommentsInfoItemExtractor(row, track))
            if (collector.items.size == before) {
                root = null
                continue
            }
            val item = collector.items.last()
            val parent = root
            val mention = recipient.find(row.getString("body", "").trimStart())?.groupValues?.get(1)?.lowercase(Locale.ROOT)
            // A mention alone is not a thread. SoundCloud places responses directly after
            // the root, with the same millisecond timestamp and a newer comment ID.
            if (parent != null && mention != null && mention in participants &&
                parent.getLong("timestamp", -1L) >= 0 && row["timestamp"] == parent["timestamp"] &&
                row["track_id"] == parent["track_id"] && id > parent.getLong("id")
            ) {
                replies.add(item)
            } else {
                finish()
                roots.add(item)
                root = row
                participants.clear()
            }
            row.getObject("user").getString("permalink")?.lowercase(Locale.ROOT)?.let(participants::add)
        }
        finish()
        val next = result.getString("next_href")?.takeIf { it.isNotBlank() && it != page.url }?.let {
            Page(it, null, seen.toList().takeLast(200), null, null)
        }
        return InfoItemsPage(roots, next, collector.errors)
    }
}
