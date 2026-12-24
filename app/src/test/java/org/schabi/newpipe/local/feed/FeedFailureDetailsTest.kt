package org.schabi.newpipe.local.feed

import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.AccountTerminatedException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.local.feed.service.FeedLoadService

class FeedFailureDetailsTest {
    @Test
    fun fastAndTemporaryFailuresDoNotImplyTermination() {
        val terminated = AccountTerminatedException("terminated")
        assertEquals(FeedFailureReason.FAST, FeedFailureReason.from(terminated, fast = true))
        assertEquals(FeedFailureReason.TERMINATED, FeedFailureReason.from(terminated, fast = false))
        assertEquals(FeedFailureReason.UNAVAILABLE, FeedFailureReason.from(ContentNotAvailableException("missing"), fast = false))
        assertEquals(FeedFailureReason.TEMPORARY, FeedFailureReason.from(java.io.IOException(), fast = false))
    }

    @Test
    fun extractsUniqueSubscriptionIdsFromRequestErrors() {
        val errors = listOf(
            FeedLoadService.RequestException(42L, "42:url", IllegalStateException("first")),
            IllegalArgumentException("unrelated"),
            FeedLoadService.RequestException(7L, "7:url", IllegalStateException("second")),
            FeedLoadService.RequestException(42L, "42:url", IllegalStateException("duplicate"))
        )

        assertEquals(listOf(42L, 7L), FeedFailureDetails.subscriptionIds(errors))
    }

    @Test
    fun ignoresNonRequestErrors() {
        assertEquals(
            emptyList<Long>(),
            FeedFailureDetails.subscriptionIds(listOf(IllegalStateException("generic")))
        )
    }
}
