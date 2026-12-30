/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.soundcloud.extractors

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.extractor.Page

class SoundcloudThreadsTest {
    private val track = "https://soundcloud.com/example/track"

    private fun comment(id: Int, name: String, body: String, time: Int = 103005) = """{"id":$id,"track_id":1,"timestamp":$time,"body":"$body","created_at":"2026-01-01T00:00:00Z","user":{"permalink":"$name","username":"$name","permalink_url":"https://soundcloud.com/$name"}}"""

    private fun collect(rows: List<String>, page: Page = Page("first")) = SoundcloudThreads.collect(
        1,
        track,
        JsonParser.`object`().from("""{"collection":[${rows.joinToString()}],"next_href":"next"}"""),
        page
    )

    @Test
    fun showsTimedConversationOnceAndPagesReplies() {
        val root = comment(1, "author", "Song?")
        val replies = (2..24).map { comment(it, "guest", "@author Track title") }
        val page = collect(listOf(root) + replies + replies.last())
        val parent = page.items.single()
        assertEquals(23, parent.replyCount)
        val first = (parent.replies as SoundcloudThreads.Replies).read()
        assertEquals(20, first.items.size)
        assertEquals(track, first.items.first().url)
        assertEquals(103, first.items.first().streamPosition)
        val last = (first.nextPage as SoundcloudThreads.Replies).read()
        assertEquals(3, last.items.size)
        assertNull(last.nextPage)
        assertEquals(1, collect(listOf(replies.last(), comment(25, "a", "Hello")), page.nextPage).items.size)
    }

    @Test
    fun leavesOrphanUnrelatedEarlierAndDifferentTimestampCommentsVisible() {
        val page = collect(
            listOf(
                comment(1, "a", "@deleted Hello"),
                comment(2, "b", "@a Different", 103006),
                comment(4, "c", "Unrelated", 103006),
                comment(3, "d", "@c Earlier", 103006),
                comment(5, "e", "@other Same time", 103006)
            )
        )
        assertEquals(5, page.items.size)
        page.items.forEach { assertNull(it.replies) }
    }
}
