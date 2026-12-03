/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LocalMediaTapQueueModeTest {
    @Test
    fun defaultAndUnknownPreferenceSelectOnlyTheTappedItem() {
        val rows = (1L..4L).map(::item)
        for (key in listOf(null, "unknown", "single")) {
            val queue = LocalMediaTapQueueMode.fromKey(key).queue(rows[2], rows)
            assertEquals(listOf(rows[2].contentUri), queue.streams.map { it.url })
            assertEquals(0, queue.index)
            assertFalse(queue.shouldOpenQueueOnStart())
        }
    }

    @Test
    fun followingAndAllPreserveDisplayedOrderAndSelectedIdentity() {
        val rows = listOf(item(4), item(1), item(3), item(2))
        val following = LocalMediaTapQueueMode.FOLLOWING.queue(rows[1], rows)
        assertEquals(rows.drop(1).map { it.contentUri }, following.streams.map { it.url })
        assertEquals(0, following.index)
        val all = LocalMediaTapQueueMode.ALL.queue(rows[1], rows)
        assertEquals(rows.map { it.contentUri }, all.streams.map { it.url })
        assertEquals(1, all.index)
        assertEquals(rows[1].contentUri, all.item!!.url)
    }

    @Test
    fun staleSelectionNeverStartsAnUnrelatedFirstItem() {
        val selected = item(9)
        for (mode in LocalMediaTapQueueMode.entries) {
            val queue = mode.queue(selected, listOf(item(1), item(2)))
            assertEquals(listOf(selected.contentUri), queue.streams.map { it.url })
            assertEquals(0, queue.index)
        }
    }

    private fun item(id: Long) = LocalMediaItem(
        mediaStoreId = id,
        contentUri = "content://audio/$id",
        title = "Track $id",
        artist = "Artist",
        album = "Album",
        folder = "Music",
        mimeType = "audio/mpeg",
        durationSeconds = 60,
        addedAtSeconds = id,
        isVideo = false
    )
}
