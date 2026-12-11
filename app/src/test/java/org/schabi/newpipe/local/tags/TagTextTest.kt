/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TagTextTest {
    @Test fun unicodeAndCaseDeduplicateWithoutDeletingOriginalLabels() {
        val tags = TagText.tags(listOf("  Physics  ", "physics", "Cafe\u0301", "Café", "علوم", "bad\nlabel"))
        assertEquals(mapOf("physics" to "Physics", "café" to "Café", "علوم" to "علوم"), tags)
        assertNull(TagText.key("x".repeat(161)))
        assertNull(TagText.label(" "))
        assertEquals(100, TagText.tags(List(120) { "Tag $it" }).size)
    }

    @Test fun canonicalPageChecksRejectCredentialAndMediaQueryParameters() {
        assertTrue(TagCollector.safePage("https://www.youtube.com/watch?v=abcdefghijk", "abcdefghijk"))
        assertTrue(TagCollector.safePage("https://example.invalid/video/id", "id"))
        assertFalse(TagCollector.safePage("https://example.invalid/video?token=secret", "id"))
        assertFalse(TagCollector.safePage("https://user:password@example.invalid/video", "id"))
        assertFalse(TagCollector.safePage("file:///private", "id"))
        assertFalse(TagCollector.safePage("https://www.youtube.com/watch?v=abcdefghijk&token=x", "abcdefghijk"))
    }
}
