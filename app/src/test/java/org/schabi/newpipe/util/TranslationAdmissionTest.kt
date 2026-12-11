/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TranslationAdmissionTest {
    @Test
    fun boundsPendingCreationsAndActiveSessionsAndReleaseIsIdempotent() {
        val gate = TranslationAdmission(2)
        val first = checkNotNull(gate.tryAcquire())
        val second = checkNotNull(gate.tryAcquire())
        repeat(100) { assertNull(gate.tryAcquire()) }
        first.close()
        first.close()
        val next = checkNotNull(gate.tryAcquire())
        assertNull(gate.tryAcquire())
        second.close()
        next.close()
        assertNotNull(gate.tryAcquire())
    }
}
