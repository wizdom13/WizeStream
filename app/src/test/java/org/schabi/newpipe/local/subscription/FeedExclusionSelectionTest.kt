/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.database.subscription.SubscriptionEntity

class FeedExclusionSelectionTest {
    @Test
    fun matchingSelectionSurvivesSearchAndLiveUpdatesWithoutSelectingOtherProfiles() {
        val music = channel("Music")
        val news = channel("News")
        val hidden = channel("Not excluded")
        val foreign = channel("Foreign", "other")
        val channels = listOf(music, news, hidden, foreign)
        val exclusions = listOf(music, news, foreign).map(FeedExclusionSelection::key).toSet()
        val model = FeedExclusionSelection("profile")
        model.update(channels, exclusions)
        assertEquals(listOf(music, news), model.visible)
        model.query = "Music"
        model.toggleVisible()
        model.query = "News"
        assertFalse(model.allVisibleSelected())
        model.toggleVisible()
        assertEquals(setOf(FeedExclusionSelection.key(music), FeedExclusionSelection.key(news)), model.selectedKeys)
        model.toggleVisible()
        assertEquals(setOf(FeedExclusionSelection.key(music)), model.selectedKeys)
        model.query = ""
        model.toggleVisible()
        assertTrue(model.allVisibleSelected())
        model.update(channels, setOf(FeedExclusionSelection.key(news)))
        assertEquals(listOf(news), model.visible)
        assertEquals(setOf(FeedExclusionSelection.key(news)), model.selectedKeys)
        model.toggle(foreign)
        assertEquals(setOf(FeedExclusionSelection.key(news)), model.selectedKeys)
    }

    @Test
    fun restoredSelectionUsesIdentityAndDropsUnsubscribedChannels() {
        val first = channel("First")
        val second = channel("Second")
        val keys = listOf(first, second).map(FeedExclusionSelection::key).toSet()
        val restored = FeedExclusionSelection("profile", keys)
        val renamed = first.copy(name = "Renamed", handle = "@creator")
        restored.update(listOf(renamed), keys)
        restored.query = "@creator"
        assertEquals(listOf(renamed), restored.visible)
        assertTrue(restored.isSelected(renamed))
        assertEquals(setOf(FeedExclusionSelection.key(first)), restored.selectedKeys)
    }

    private fun channel(name: String, profile: String = "profile") = SubscriptionEntity(serviceId = 0, url = "https://example.com/$name", name = name, profileId = profile)
}
