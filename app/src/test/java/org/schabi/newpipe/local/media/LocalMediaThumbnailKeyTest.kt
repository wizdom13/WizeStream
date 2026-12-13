/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMediaThumbnailKeyTest {
    private val source = LocalMediaThumbnailKey(
        "content://fixture/audio",
        -1L,
        false,
        "audio/mpeg",
        "content://fixture/cover"
    )

    @Test
    fun artworkSelectionAndOtherDecoderInputsHaveDistinctCacheEntries() {
        val cache = hashMapOf(source to "original artwork")
        assertEquals("original artwork", cache[source.copy()])
        assertNull(cache[source.copy(thumbnailUri = "content://fixture/new-cover")])
        assertNull(cache[source.copy(thumbnailUri = null)])
        assertNull(cache[source.copy(mimeType = "audio/ogg")])
        assertNull(cache[source.copy(mediaStoreId = 5L)])
        assertNull(cache[source.copy(isVideo = true)])
        assertNull(cache[source.copy(contentUri = "content://fixture/other-audio")])
    }

    @Test
    fun retiredBindingCannotDeliverToARecycledViewWithTheSameKey() {
        val first = LocalMediaThumbnailRequest(source)
        val replacement = LocalMediaThumbnailRequest(source.copy())
        assertEquals(first.key, replacement.key)
        assertTrue(first.owns(first))
        assertFalse(first.owns(replacement))
        assertFalse(first.owns(null))
        assertTrue(replacement.owns(replacement))
    }
}
