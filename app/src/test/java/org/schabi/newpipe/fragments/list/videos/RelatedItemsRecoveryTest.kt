package org.schabi.newpipe.fragments.list.videos

import io.reactivex.rxjava3.core.Single
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.mock

class RelatedItemsRecoveryTest {
    @Test
    fun cachedResultDoesNotFetch() {
        val cached = mock(RelatedItemsInfo::class.java)
        var calls = 0
        RelatedItemsRecovery.load(cached) {
            calls++
            Single.error(AssertionError("Unexpected fetch"))
        }.test().assertResult(cached)
        assertEquals(0, calls)
    }

    @Test
    fun missingResultIsFetchedLazily() {
        val recovered = mock(RelatedItemsInfo::class.java)
        var calls = 0
        val result = RelatedItemsRecovery.load(null) {
            calls++
            Single.just(recovered)
        }
        assertEquals(0, calls)
        result.test().assertResult(recovered)
        assertEquals(1, calls)
    }

    @Test
    fun recoveryFailureReachesTheExistingErrorHandler() {
        val failure = IllegalStateException("Unavailable")
        RelatedItemsRecovery.load(null) {
            throw failure
        }.test().assertError(failure).assertNoValues()
    }
}
