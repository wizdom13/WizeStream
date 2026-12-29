// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.extractor.comments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.player.ui.FullscreenCommentsSidebar

class UnsupportedCommentsTest {
    private val url = "https://media.ccc.de/v/a43a7b29-fe68-5640-9124-d8eda725fd84"

    @Test
    fun unsupportedRequestsReturnDisabledPageForEitherSort() {
        for (sort in CommentSortOrder.values()) {
            val result = CommentsInfo.getInfo(ServiceList.MediaCCC, url, sort)
            assertTrue(result.isCommentsDisabled)
            assertTrue(result.relatedItems.isEmpty())
            assertNull(result.nextPage)
            assertEquals(sort, result.sortOrder)
            assertEquals(url, result.url)
        }
    }

    @Test
    fun fullscreenChecksServiceBeforeShowingAction() {
        assertFalse(FullscreenCommentsSidebar.supports(ServiceList.MediaCCC.serviceId, url))
        assertTrue(FullscreenCommentsSidebar.supports(ServiceList.YouTube.serviceId, "https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
    }
}
