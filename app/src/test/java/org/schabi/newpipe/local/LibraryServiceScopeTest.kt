/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.local.feed.FeedScope

class LibraryServiceScopeTest {
    @Test
    fun followPreservesTheSelectedProviderAndYoutubeMode() {
        val selected = FeedScope(0, SubscriptionEntity.YOUTUBE_MODE_MUSIC)
        val scope = LibraryServiceScope.resolve(LibraryServiceScope.FOLLOW_SELECTED, selected)
        assertEquals(selected, scope)
        assertTrue(scope.includes(SubscriptionEntity(serviceId = 0, youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_MUSIC)))
        assertFalse(scope.includes(SubscriptionEntity(serviceId = 0, youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_REGULAR)))
        assertFalse(scope.includes(SubscriptionEntity(serviceId = 11)))
    }

    @Test
    fun explicitProviderAndAllDoNotChangeWithNavigation() {
        val selected = FeedScope(11, SubscriptionEntity.YOUTUBE_MODE_REGULAR)
        val youtube = LibraryServiceScope.resolve(0, selected)
        assertEquals(FeedScope(0, SubscriptionEntity.YOUTUBE_MODE_ALL), youtube)
        assertTrue(youtube.includes(SubscriptionEntity(serviceId = 0, youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_MUSIC)))
        assertFalse(youtube.includes(SubscriptionEntity(serviceId = 11)))
        val all = LibraryServiceScope.resolve(LibraryServiceScope.ALL_SERVICES, selected)
        assertEquals(FeedScope(LibraryServiceScope.ALL_SERVICES, SubscriptionEntity.YOUTUBE_MODE_ALL), all)
        assertTrue(all.includes(SubscriptionEntity(serviceId = 11)))
        assertTrue(all.includes(SubscriptionEntity(serviceId = 2_000_000_001)))
    }
}
