/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.recommendations.RecommendationHomeTabs

class TagsHomeTabTest {
    @Test fun additiveStableIdRoundTripsWithoutChangingDefaults() {
        val tag = Tab.Type.TAGS.tab
        val tabs = listOf(Tab.Type.HISTORY.tab, tag, Tab.Type.FEED.tab)
        assertEquals(14, tag.tabId)
        assertEquals(tabs, TabsJsonHelper.getTabsFromJson(TabsJsonHelper.getJsonToSave(tabs)))
        assertFalse(TabsJsonHelper.getDefaultTabs().contains(tag))
        assertTrue(Tab.from(14) is TagsTab)
    }

    @Test fun syncPreservesBothDeviceLocalDiscoverySections() {
        val local = listOf(Tab.Type.FEED.tab, Tab.Type.TAGS.tab, Tab.Type.RECOMMENDATIONS.tab)
        val incoming = listOf(Tab.Type.HISTORY.tab)
        assertEquals(
            listOf(Tab.Type.HISTORY.tab, Tab.Type.TAGS.tab, Tab.Type.RECOMMENDATIONS.tab),
            RecommendationHomeTabs.preserve(local, incoming)
        )
    }
}
