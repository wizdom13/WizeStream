package org.schabi.newpipe.recommendations

import org.schabi.newpipe.settings.tabs.RecentActionsTab
import org.schabi.newpipe.settings.tabs.Tab
import org.schabi.newpipe.settings.tabs.TagsTab

/** Home-tab sync must not remove device-local discovery destinations. */
object RecommendationHomeTabs {
    private fun deviceLocal(tab: Tab): Boolean = tab is Tab.RecommendationsTab || tab is TagsTab || tab is RecentActionsTab

    fun preserve(local: List<Tab>, incoming: List<Tab>): List<Tab> {
        val retained = local.withIndex().filter { deviceLocal(it.value) }
        if (retained.isEmpty()) return incoming
        return incoming.filterNot(::deviceLocal).toMutableList().apply {
            for ((index, tab) in retained) add(index.coerceAtMost(size), tab)
        }
    }
}
