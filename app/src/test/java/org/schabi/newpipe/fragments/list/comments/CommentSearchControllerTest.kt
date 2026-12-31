package org.schabi.newpipe.fragments.list.comments

import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.extractor.comments.CommentsInfoItem

class CommentSearchControllerTest {
    @Test
    fun matchesTextOrAuthorAndClearingRestoresEveryLoadedPage() {
        val first = comment("An interesting VIDEO", "Alice")
        val second = comment("مرحبا بالعالم", "Bob")
        val state = CommentSearchController()
        state.initial(listOf(first))
        state.query = "bob"
        assertEquals(emptyList<CommentsInfoItem>(), state.matches())
        state.append(listOf(second))
        assertEquals(listOf(second), state.matches())
        state.query = " video "
        assertEquals(listOf(first), state.matches())
        state.query = "مرحبا"
        assertEquals(listOf(second), state.matches())
        state.query = ""
        assertEquals(listOf(first, second), state.matches())
    }

    @Test
    fun restoringFilteredHistoryKeepsUnfilteredCommentsAndSortingReloadDropsOldPages() {
        val state = CommentSearchController()
        val first = comment("First", "Author")
        val second = comment("Second", "Author")
        state.initial(listOf(first))
        state.append(listOf(second))
        state.query = "Second"
        val restored = CommentSearchController()
        restored.restore(state.snapshot())
        restored.initial(listOf(first))
        assertEquals(listOf(first, second), restored.matches())
        restored.clearItems()
        restored.initial(listOf(second))
        assertEquals(listOf(second), restored.matches())
    }

    @Test
    fun pinnedOnlyFiltersAllLoadedPagesAndCanBeCleared() {
        val pinned = comment("Pinned", "Creator").apply { isPinned = true }
        val normal = comment("Normal", "Viewer")
        val state = CommentSearchController()
        state.initial(listOf(pinned))
        state.append(listOf(normal))
        state.pinnedOnly = true
        assertEquals(listOf(pinned), state.matches())
        state.query = "normal"
        assertEquals(emptyList<CommentsInfoItem>(), state.matches())
        state.query = ""
        state.pinnedOnly = false
        assertEquals(listOf(pinned, normal), state.matches())
    }

    @Test
    fun creatorUsesServiceAndChannelAcrossPagesAndCombinesWithOtherFilters() {
        val channel = "https://www.youtube.com/channel/UCabc"
        val creator = comment("One", "Owner").apply { uploaderUrl = "$channel/" }
        val pinned = comment("Two", "Owner").apply {
            uploaderId = "UCabc"
            isPinned = true
        }
        val viewer = comment("Two", "Owner").apply {
            uploaderUrl = "https://www.youtube.com/channel/UCABC"
            isHeartedByUploader = true
            isPinned = true
        }
        val other = CommentsInfoItem(1, "url", "Other").apply { uploaderUrl = channel }
        val state = CommentSearchController()
        state.setCreator(0, channel)
        state.creatorOnly = true
        state.initial(listOf(viewer, other, creator))
        state.append(listOf(pinned))
        assertEquals(listOf(creator, pinned), state.matches())
        state.pinnedOnly = true
        assertEquals(listOf(pinned), state.matches())
        state.query = "One"
        assertEquals(emptyList<CommentsInfoItem>(), state.matches())
        state.query = ""
        state.setCreator(0, null)
        assertEquals(listOf(viewer, pinned), state.matches())
    }

    @Test
    fun localOrderKeepsProviderPagesIntactAndUnknownDatesLast() {
        val controller = CommentSearchController()
        val undated = comment("one", "a").apply { likeCount = 3 }
        val dated = comment("two", "b").apply {
            likeCount = 1
            uploadDate = org.schabi.newpipe.extractor.localization.DateWrapper(java.time.OffsetDateTime.now())
        }
        controller.initial(listOf(undated))
        controller.append(listOf(dated))
        controller.order = CommentSearchController.Order.OLDEST
        assertEquals(listOf(dated, undated), controller.matches())
        controller.order = CommentSearchController.Order.LIKES
        assertEquals(listOf(undated, dated), controller.matches())
        controller.order = CommentSearchController.Order.PROVIDER
        assertEquals(controller.snapshot(), controller.matches())
    }

    private fun comment(text: String, author: String) = CommentsInfoItem(0, "https://example.org/$author", text).apply {
        setCommentText(text)
        uploaderName = author
    }
}
