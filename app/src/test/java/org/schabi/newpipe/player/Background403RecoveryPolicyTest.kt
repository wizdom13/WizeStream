/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Background403RecoveryPolicyTest {
    @Test
    fun delayedRetriesAreBoundedAndDoNotRestartAfterShortFailures() {
        val policy = Background403RecoveryPolicy()
        assertEquals(Background403RecoveryPolicy.Attempt(1, 10_000), policy.acquire("item", 1_000))
        assertEquals(Background403RecoveryPolicy.Attempt(2, 30_000), policy.acquire("item", 11_000))
        assertNull(policy.acquire("item", 41_000))
        assertNull(policy.acquire("item", 610_999))
        assertEquals(Background403RecoveryPolicy.Attempt(1, 10_000), policy.acquire("item", 611_000))
    }

    @Test
    fun differentItemsAndExplicitRetirementHaveIndependentBudgets() {
        val policy = Background403RecoveryPolicy()
        policy.acquire("a", 0)
        policy.acquire("a", 10)
        assertNull(policy.acquire("a", 20))
        assertEquals(1, policy.acquire("b", 21)?.number)
        policy.reset()
        assertEquals(1, policy.acquire("b", 22)?.number)
    }

    @Test
    fun onlyRequestedBackgroundYoutubeVod403IsEligible() {
        assertTrue(Background403RecoveryPolicy.eligible(403, true, true, true, true, true))
        assertFalse(Background403RecoveryPolicy.eligible(401, true, true, true, true, true))
        assertFalse(Background403RecoveryPolicy.eligible(403, false, true, true, true, true))
        assertFalse(Background403RecoveryPolicy.eligible(403, true, false, true, true, true))
        assertFalse(Background403RecoveryPolicy.eligible(403, true, true, false, true, true))
        assertFalse(Background403RecoveryPolicy.eligible(403, true, true, true, false, true))
        assertFalse(Background403RecoveryPolicy.eligible(403, true, true, true, true, false))
    }
}
