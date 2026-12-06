/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OriginalTitleLookupTest {
    @Test
    fun boundedRequestsDeduplicateAndCacheResults() {
        val tasks = ArrayDeque<Runnable>()
        val titles = mutableListOf<String?>()
        var requests = 0
        val lookup = OriginalTitleLookup(Executor { tasks.add(it) }, { 0L }, {
            requests++
            it.uppercase()
        }, maxPending = 1, maxCache = 2)
        lookup.request("first") { titles.add(it) }
        lookup.request("first") { titles.add(it) }
        lookup.request("second") { titles.add(it) }
        assertEquals(1, tasks.size)
        tasks.removeFirst().run()
        assertEquals(listOf("FIRST", "FIRST"), titles)
        lookup.request("first") { titles.add(it) }
        assertEquals(1, requests)
        assertEquals(listOf("FIRST", "FIRST", "FIRST"), titles)
    }

    @Test
    fun missingTitlesHaveShortCooldownAndCanBeRetried() {
        var time = 0L
        var calls = 0
        val lookup = OriginalTitleLookup(Executor { it.run() }, { time }, {
            calls++
            if (calls == 1) null else "Original"
        })
        var title: String? = null
        lookup.request("video") { title = it }
        lookup.request("video") { title = it }
        assertEquals(1, calls)
        assertNull(title)
        time = 30_001L
        lookup.request("video") { title = it }
        assertEquals(2, calls)
        assertEquals("Original", title)
    }

    @Test
    fun parsesOriginalMetadataWithoutGuessingOrTranslating() {
        assertEquals("日本語のタイトル", OriginalVideoTitles.parseTitle("""{"title":"日本語のタイトル"}"""))
        assertNull(OriginalVideoTitles.parseTitle("""{"title":""}"""))
        assertTrue(OriginalVideoTitles.requestUrl("abcdefghijk").startsWith("https://www.youtube.com/oembed?"))
    }
}
