/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.learning

import io.reactivex.rxjava3.core.Single
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class LearningCourseLauncherQueueTest {
    @Test
    fun selectedLessonOnLaterPageRetainsItsAbsoluteIndexAndContinuation() {
        val first = lesson("first")
        val second = lesson("second")
        val selected = lesson("selected")
        val following = lesson("following")
        val secondPage = Page("https://example.com/page/2")
        val thirdPage = Page("https://example.com/page/3")
        val followingPage = Page("https://example.com/page/4")
        val fetched = mutableListOf<Page>()
        val queue = LearningCourseLauncher.remoteQueue(
            0,
            "https://example.com/course",
            StreamEntity(selected),
            listOf(first),
            secondPage,
            mutableSetOf()
        ) { page ->
            fetched.add(page)
            when (page.url) {
                secondPage.url -> Single.just(InfoItemsPage(listOf(second), thirdPage, emptyList()))
                thirdPage.url -> Single.just(InfoItemsPage(listOf(selected, following), followingPage, emptyList()))
                else -> error("Unexpected page")
            }
        }.blockingGet()

        assertEquals(listOf(secondPage, thirdPage), fetched)
        assertEquals(2, queue.index)
        assertEquals(selected.url, queue.item!!.url)
        assertEquals(listOf(first.url, second.url, selected.url, following.url), queue.streams.map { it.url })
        assertFalse(queue.isComplete)
    }

    private fun lesson(name: String) = StreamInfoItem(0, "https://example.com/$name", name, StreamType.VIDEO_STREAM)
}
