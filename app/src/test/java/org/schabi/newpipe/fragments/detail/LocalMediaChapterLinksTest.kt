/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.download.PreciseStreamSegment
import org.schabi.newpipe.download.ResolvedOfflineMedia
import org.schabi.newpipe.player.playqueue.PlayQueueItem

class LocalMediaChapterLinksTest {
    @Test
    fun targetCarriesExactFileIdentityProfileAndSubsecondPosition() {
        val item = audio()
        val chapter = PreciseStreamSegment("Chapter", 1234)
        val target = requireNotNull(LocalMediaChapterLinks.target(item, media(), "profile", chapter))
        assertEquals(PlayQueueItem.LOCAL_SERVICE_ID, target.serviceId)
        assertEquals(item.url, target.url)
        assertEquals(item.url, target.localUri)
        assertEquals("identity", target.localIdentity)
        assertEquals("profile", target.profileId)
        assertEquals(1, target.seconds)
        assertEquals(1234L, target.positionMillis)
    }

    @Test
    fun missingFileIdentityAndOutOfRangePositionsCannotStartPlayback() {
        val item = audio()
        assertNull(LocalMediaChapterLinks.target(item, media().copy(identity = ""), "profile", PreciseStreamSegment("A", 0)))
        assertNull(LocalMediaChapterLinks.target(item, media(), "profile", PreciseStreamSegment("A", 5000)))
        assertNull(LocalMediaChapterLinks.target(item, media(), "", PreciseStreamSegment("A", 0)))
    }

    private fun audio() = PlayQueueItem.localMedia(
        "Audio", "content://media/audio/123", 5, "Artist", null, null, "audio/mpeg", 123, false, null
    )

    private fun media() = ResolvedOfflineMedia("identity", emptyList(), emptyList(), null, 5000)
}
