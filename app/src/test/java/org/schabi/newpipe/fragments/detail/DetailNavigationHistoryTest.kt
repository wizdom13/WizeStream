/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.os.Looper
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.mockStatic
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.learning.LearningPlaylistContext
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.playqueue.PlaylistPlayQueue
import org.schabi.newpipe.util.ExtractorHelper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DetailNavigationHistoryTest {
    @Test
    fun longAlternatingNavigationKeepsRecentBackOrderAndOriginalQueues() {
        val history = DetailNavigationHistory()
        val visits = List(100) { visit -> queue(if (visit % 2 == 0) "a" else "b", title = "Visit $visit") }
        visits.forEach { history.push(entry(it), it) }

        assertEquals(DetailNavigationHistory.MAX_ENTRIES, history.size())
        for (visit in visits.takeLast(DetailNavigationHistory.MAX_ENTRIES).asReversed()) {
            assertSame(visit, history.pop(visits.last()).playQueue)
        }
        assertTrue(history.isEmpty())
        assertTrue("Eviction must not dispose queues owned elsewhere", visits.none { it.isDisposed })
    }

    @Test
    fun duplicateTopDoesNotGrowHistoryAndServiceReattachmentReplacesNewestMatch() {
        val history = DetailNavigationHistory()
        val first = queue("a", title = "First visit")
        val intervening = queue("b")
        val newest = queue("a", title = "Latest visit")
        history.push(entry(first), first)
        history.push(entry(intervening), intervening)
        history.push(entry(newest), newest)
        history.push(entry(queue("a")), newest)
        assertEquals(3, history.size())
        newest.dispose()

        val replacement = queue("a", title = "New service queue").apply { setRecovery(0, 42_123L) }
        history.replaceQueue(replacement, replacement)
        assertSame(replacement, history.findQueue(replacement)!!.playQueue)
        assertEquals("Latest visit", history.peek()!!.title)
        assertSame(replacement, history.pop(replacement).playQueue)
        assertSame(intervening, history.pop(replacement).playQueue)
        assertSame(first, history.peek()!!.playQueue)
        assertEquals(42_123L, replacement.item!!.recoveryPosition)
        assertFalse(replacement.isDisposed)
    }

    @Test
    fun activeQueueIdentityWinsOverNewerEqualStreamsWithDifferentSelectionAndRecovery() {
        val history = DetailNavigationHistory()
        val active = queue("same playlist", 2, "Active visit").apply { setRecovery(0, 12_345L) }
        val intervening = queue("other")
        val displayed = queue("same playlist", 2, "Displayed visit").apply {
            index = 1
            setRecovery(1, 67_890L)
        }
        assertTrue(active.equalStreams(displayed))
        history.push(entry(active), active)
        history.push(entry(intervening), active)
        history.push(entry(displayed), active)
        val displayedEntry = checkNotNull(history.peek())

        val activeEntry = checkNotNull(history.findQueue(active))
        assertSame(active, activeEntry.playQueue)
        activeEntry.title = "Updated active metadata"
        history.replaceQueue(active, active)

        assertSame(displayedEntry, history.peek())
        assertSame(displayed, displayedEntry.playQueue)
        assertEquals("Displayed visit 1", displayedEntry.title)
        assertEquals(1, displayed.index)
        assertEquals(67_890L, displayed.item!!.recoveryPosition)
        assertEquals(0, active.index)
        assertEquals(12_345L, active.item!!.recoveryPosition)
        assertSame(displayed, history.pop(active).playQueue)
        assertSame(intervening, history.pop(active).playQueue)
        assertSame(activeEntry, history.peek())
        assertEquals("Updated active metadata", history.peek()!!.title)
    }

    @Test
    fun inactiveItemBudgetEvictsOldestQueuesWithoutTruncatingRetainedPlaylists() {
        val history = DetailNavigationHistory(maxEntries = 10, maxInactiveItems = 5)
        val oldest = queue("oldest", 2)
        val middle = queue("middle", 2)
        val recent = queue("recent", 2)
        val current = queue("current")
        listOf(oldest, middle, recent, current).forEach { history.push(entry(it), null) }

        assertEquals(3, history.size())
        assertNull(history.findQueue(oldest))
        assertSame(current, history.pop(null).playQueue)
        assertSame(recent, history.pop(null).playQueue)
        assertSame(middle, history.peek()!!.playQueue)
        assertEquals(2, oldest.size())
        assertFalse(oldest.isDisposed)
        assertEquals(2, recent.size())
        assertEquals(2, middle.size())
    }

    @Test
    fun oversizedCurrentAndActiveQueuesSurviveUntilRetiredWithoutDisplacingSmallHistory() {
        val history = DetailNavigationHistory(maxEntries = 4, maxInactiveItems = 4)
        val oldSmall = queue("old small", 2)
        val playing = queue("playing", 10)
        val recentSmall = queue("recent small")
        val displayed = queue("displayed", 12)
        history.push(entry(oldSmall), null)
        history.push(entry(playing), playing)
        history.push(entry(recentSmall), playing)
        history.push(entry(displayed), playing)
        assertEquals(4, history.size())
        assertSame(displayed, history.peek()!!.playQueue)
        assertSame(playing, history.findQueue(playing)!!.playQueue)

        val next = queue("next")
        history.push(entry(next), playing)
        assertEquals(4, history.size())
        assertNull(history.findQueue(displayed))
        assertSame(oldSmall, history.findQueue(oldSmall)!!.playQueue)
        assertSame(recentSmall, history.findQueue(recentSmall)!!.playQueue)
        assertSame(playing, history.findQueue(playing)!!.playQueue)

        history.trim(null)
        assertNull(history.findQueue(playing))
        assertEquals(3, history.size())
        assertEquals(10, playing.size())
        assertEquals(12, displayed.size())
        assertFalse(playing.isDisposed)
        assertFalse(displayed.isDisposed)
    }

    @Test
    fun repeatedVisitsToActiveQueueCannotPinUnlimitedEntries() {
        val history = DetailNavigationHistory(maxEntries = 4, maxInactiveItems = 4)
        val playing = queue("playing", 10)
        repeat(30) { visit ->
            history.push(entry(playing), playing)
            history.push(entry(queue("visit $visit")), playing)
            assertTrue(history.size() <= 4)
            assertSame(playing, history.findQueue(playing)!!.playQueue)
        }
        assertFalse(playing.isDisposed)
        assertEquals(10, playing.size())
    }

    @Test
    fun budgetRecountsQueueGrowthAndActivePlayerChanges() {
        val history = DetailNavigationHistory(maxEntries = 10, maxInactiveItems = 3)
        val expanding = queue("expanding", 2)
        val current = queue("current")
        history.push(entry(expanding), expanding)
        history.push(entry(current), expanding)
        expanding.append(List(5) { item("appended $it") })
        history.trim(expanding)
        assertSame(expanding, history.findQueue(expanding)!!.playQueue)

        history.replaceQueue(current, current)
        assertNull(history.findQueue(expanding))
        assertSame(current, history.peek()!!.playQueue)
        assertEquals(7, expanding.size())
        assertFalse(expanding.isDisposed)
    }

    @Test
    fun returningToRetainedQueuePreservesSelectionRecoveryAndShuffleBackup() {
        val history = DetailNavigationHistory(maxEntries = 3, maxInactiveItems = 10)
        val original = List(4) { item("track $it") }
        val playlist = LocalMediaPlayQueue(original, 2)
        playlist.shuffle()
        playlist.index = playlist.streams.indexOf(original[2])
        playlist.setRecovery(playlist.index, 75_321L)
        val index = playlist.index
        val order = playlist.streams.toList()
        history.push(entry(playlist), playlist)
        history.push(entry(queue("other")), null)

        history.pop(null)
        val returned = history.peek()!!.playQueue
        assertSame(playlist, returned)
        assertEquals(index, returned.index)
        assertEquals(order, returned.streams)
        assertTrue(returned.isShuffled)
        assertEquals(75_321L, returned.item!!.recoveryPosition)
        returned.unshuffle()
        assertEquals(original, returned.streams)
        assertSame(original[2], returned.item)
        assertFalse(returned.isDisposed)
    }

    @Test
    fun returningToPaginatedQueueKeepsItsContinuationAndLearningContext() {
        val page = Page("https://playlist.invalid/next", "continuation", listOf("page-id"), mapOf("cookie" to "value"), byteArrayOf(1, 2, 3))
        val first = StreamInfoItem(0, "first", "First", StreamType.VIDEO_STREAM)
        val playlist = PlaylistPlayQueue(0, "https://playlist.invalid/list", page, listOf(first), 0)
        val learning = LearningPlaylistContext("course", "Course", "profile")
        playlist.learningPlaylistContext = learning
        playlist.setRecovery(0, 31_000L)
        val history = DetailNavigationHistory()
        history.push(entry(playlist), null)
        history.push(entry(queue("other")), null)
        history.pop(null)
        val returned = history.peek()!!.playQueue
        assertSame(playlist, returned)
        assertSame(learning, returned.learningPlaylistContext)
        var requestedPage: Page? = null
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        try {
            mockStatic(ExtractorHelper::class.java).use { extractor ->
                extractor.`when`<Single<InfoItemsPage<StreamInfoItem>>> {
                    ExtractorHelper.getMorePlaylistItems(eq(0), eq("https://playlist.invalid/list"), any(Page::class.java))
                }.thenAnswer { invocation ->
                    requestedPage = invocation.getArgument(2)
                    Single.just(InfoItemsPage(listOf(StreamInfoItem(0, "second", "Second", StreamType.VIDEO_STREAM)), null, emptyList()))
                }
                returned.fetch()
                shadowOf(Looper.getMainLooper()).idle()
                assertSame(page, requestedPage)
                assertEquals(listOf("first", "second"), returned.streams.map { it.url })
                assertEquals(31_000L, returned.item!!.recoveryPosition)
                assertTrue(returned.isComplete)
            }
        } finally {
            returned.dispose()
            RxJavaPlugins.reset()
        }
    }

    @Test
    fun clearingHistoryDropsCurrentAndActiveReferencesWithoutDisposingTheirQueues() {
        val history = DetailNavigationHistory()
        val playing = queue("playing")
        val displayed = queue("displayed")
        history.push(entry(playing), playing)
        history.push(entry(displayed), playing)
        history.clear()
        assertTrue(history.isEmpty())
        assertNull(history.peek())
        assertNull(history.findQueue(playing))
        assertNull(history.findQueue(displayed))
        assertFalse(playing.isDisposed)
        assertFalse(displayed.isDisposed)
    }

    private fun queue(id: String, count: Int = 1, title: String = id): PlayQueue = LocalMediaPlayQueue(List(count) { item("$id/$it", if (it == 0) title else "$title $it") }, 0)

    private fun item(id: String, title: String = id) = PlayQueueItem(StreamInfoItem(0, "https://video.invalid/$id", title, StreamType.VIDEO_STREAM))

    private fun entry(queue: PlayQueue): StackItem {
        val item = checkNotNull(queue.item)
        return StackItem(item.serviceId, item.url, item.title, queue)
    }
}
