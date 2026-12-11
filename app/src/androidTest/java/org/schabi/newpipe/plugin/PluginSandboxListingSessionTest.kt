/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import java.io.IOException
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Item
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Kind
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Operation
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Result

class PluginSandboxListingSessionTest {
    private class Fixture {
        var current = true
        val active = mutableSetOf<String>()
        val calls = mutableListOf<Pair<Operation, String>>()
        val listing = PluginSandboxListingSession(123, { current }, ::extract)

        fun extract(operation: Operation, value: String): Result {
            calls.add(operation to value)
            return when (operation) {
                Operation.NEXT -> {
                    check(active.remove(value))
                    Result(listOf(item("next")))
                }

                Operation.DISCARD -> {
                    active.remove(value)
                    Result(emptyList())
                }

                else -> {
                    val token = UUID.randomUUID().toString()
                    active.add(token)
                    Result(listOf(item(value)), token)
                }
            }
        }

        private fun item(title: String) = Item(
            Kind.STREAM, "https://example.invalid/watch/one", title,
            "https://example.invalid/image", null, StreamType.VIDEO_STREAM, 42, 12,
            membershipRequired = false, shortForm = false
        )
    }

    @Test
    fun continuationsAreSingleUseAndBoundToListingScopeAndSession() {
        val fixture = Fixture()
        val first = fixture.listing.first(Operation.SEARCH, "one")
        assertEquals(123, first.items.single().serviceId)
        assertNull(first.items.single().thumbnailUrl)
        val page = requireNotNull(first.nextPage)
        assertTrue(Page.isValid(page))
        assertNull(page.url)
        assertNull(page.cookies)
        assertFalse(page.ids.any { it in fixture.active })

        val other = Fixture()
        assertThrows(IOException::class.java) { other.listing.next(Operation.SEARCH, "one", page) }
        assertThrows(IOException::class.java) { fixture.listing.next(Operation.SEARCH, "two", page) }
        assertThrows(IOException::class.java) { fixture.listing.next(Operation.KIOSK, "one", page) }
        assertEquals(1, fixture.calls.size)
        assertTrue(other.calls.isEmpty())

        val next = fixture.listing.next(Operation.SEARCH, "one", page)
        assertEquals("next", next.items.single().name)
        assertNull(next.nextPage)
        assertThrows(IOException::class.java) { fixture.listing.next(Operation.SEARCH, "one", page) }
        assertEquals(2, fixture.calls.size)
        assertTrue(fixture.active.isEmpty())
    }

    @Test
    fun abandonedPagesAreBoundedAndExplicitlyDiscarded() {
        val fixture = Fixture()
        val first = requireNotNull(fixture.listing.first(Operation.SEARCH, "first").nextPage)
        repeat(40) { index ->
            fixture.listing.first(Operation.SEARCH, "query-$index")
            assertTrue(fixture.active.size <= PluginSandboxListingSession.MAX_LEASES)
        }
        assertThrows(IOException::class.java) { fixture.listing.next(Operation.SEARCH, "first", first) }
        val page = requireNotNull(fixture.listing.first(Operation.SEARCH, "last").nextPage)
        fixture.listing.discard(Operation.SEARCH, "last", page)
        assertEquals(PluginSandboxListingSession.MAX_LEASES - 1, fixture.active.size)
        assertThrows(IOException::class.java) { fixture.listing.next(Operation.SEARCH, "last", page) }
    }

    @Test
    fun retiredSessionsRejectPagesWithoutDispatchingThem() {
        val fixture = Fixture()
        val page = requireNotNull(fixture.listing.first(Operation.PLAYLIST, "https://example.invalid/list").nextPage)
        fixture.current = false
        assertThrows(IOException::class.java) {
            fixture.listing.next(Operation.PLAYLIST, "https://example.invalid/list", page)
        }
        assertThrows(IOException::class.java) { fixture.listing.first(Operation.SEARCH, "query") }
        assertEquals(1, fixture.calls.size)
    }
}
