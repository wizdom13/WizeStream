/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.recommendations.RecommendationHomeTabs

class RecentActionsTabTest {
    @Test fun additiveStableIdRoundTripsWithoutChangingDefaults() {
        val recent = Tab.Type.RECENT_ACTIONS.tab
        val tabs = listOf(Tab.Type.HISTORY.tab, recent, Tab.Type.FEED.tab)
        assertEquals(15, recent.tabId)
        assertEquals(tabs, TabsJsonHelper.getTabsFromJson(TabsJsonHelper.getJsonToSave(tabs)))
        assertFalse(TabsJsonHelper.getDefaultTabs().contains(recent))
        assertTrue(Tab.from(15) is RecentActionsTab)
    }

    @Test fun syncPreservesBothDeviceLocalDiscoverySections() {
        val local = listOf(Tab.Type.FEED.tab, Tab.Type.RECENT_ACTIONS.tab, Tab.Type.RECOMMENDATIONS.tab)
        val incoming = listOf(Tab.Type.HISTORY.tab)
        assertEquals(
            listOf(Tab.Type.HISTORY.tab, Tab.Type.RECENT_ACTIONS.tab, Tab.Type.RECOMMENDATIONS.tab),
            RecommendationHomeTabs.preserve(local, incoming)
        )
    }
}
