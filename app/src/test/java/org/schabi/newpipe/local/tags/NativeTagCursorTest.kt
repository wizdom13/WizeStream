/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import org.junit.Test

class NativeTagCursorTest {
    @Test(expected = IllegalStateException::class)
    fun rejectsCyclicContinuation() {
        val chain = NativeTagSession.CursorChain()
        chain.begin(null)
        chain.finish("a")
        chain.begin("a")
        chain.finish("b")
        chain.begin("b")
        chain.finish("a")
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsUnexpectedContinuation() {
        val chain = NativeTagSession.CursorChain()
        chain.begin(null)
        chain.finish("expected")
        chain.begin("other")
    }

    @Test
    fun newRequestRetiresPreviousCursorChain() {
        val chain = NativeTagSession.CursorChain()
        chain.begin(null)
        chain.finish("a")
        chain.begin(null)
        chain.finish("a")
        chain.begin("a")
        chain.finish(null)
    }
}
