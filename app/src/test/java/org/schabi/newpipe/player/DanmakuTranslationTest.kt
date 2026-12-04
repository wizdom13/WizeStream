/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import io.reactivex.rxjava3.disposables.Disposable
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.bulletComments.BulletCommentsInfoItem
import org.schabi.newpipe.util.RealtimeTranslationSession

class DanmakuTranslationTest {
    private class Fixture {
        var time = 0L
        var enabled = true
        var profile = "first"
        val reads = mutableListOf<Pair<String, (String?) -> Unit>>()
        val session = RealtimeTranslationSession(
            { text, result ->
                reads.add(text to result)
                Disposable.empty()
            },
            { time },
            { _, _ -> Disposable.empty() },
            { "en" },
            Runnable {}
        )
        val translation = DanmakuTranslation({ enabled }, { profile }, { time }, session)

        fun comment(text: String, millis: Long = 1000) = BulletCommentsInfoItem(0, "url", "Author").apply {
            commentText = text
            duration = Duration.ofMillis(millis)
        }
    }

    @Test
    fun timedPrefetchDoesNotMutateSourceOrWaitForTranslationAtPresentation() {
        val f = Fixture()
        val item = f.comment("original")
        f.translation.prefetch(listOf(item), 0, 0, 1f)
        assertEquals("original", f.translation.displayText(item.commentText))
        f.reads.single().second("translated")
        assertEquals("translated", f.translation.displayText(item.commentText))
        assertEquals("original", item.commentText)
        f.translation.reset()
        assertEquals("original", f.translation.displayText(item.commentText))
    }

    @Test
    fun liveFallbackPreservesArrivalOrderAndBoundsWaitingItems() {
        val f = Fixture()
        val items = List(40) { f.comment("message $it") }
        assertEquals(items.take(24), f.translation.liveMessages(items))
        f.time = 1001
        assertEquals(items.drop(24), f.translation.liveMessages(emptyList()))
        assertTrue(f.translation.liveMessages(emptyList()).isEmpty())
    }

    @Test
    fun changingProfilesDropsPendingWorkAndDisablingReturnsOriginalsImmediately() {
        val f = Fixture()
        val item = f.comment("original")
        assertTrue(f.translation.liveMessages(listOf(item)).isEmpty())
        val late = f.reads.single().second
        f.profile = "second"
        assertTrue(f.translation.liveMessages(emptyList()).isEmpty())
        late("old translation")
        assertEquals("original", f.translation.displayText(item.commentText))
        f.enabled = false
        assertEquals(listOf(item), f.translation.liveMessages(listOf(item)))
    }
}
