/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.settings.tabs

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.local.subscription.FeedGroupIcon

class HomeTabGroupIconSyncTest {
    private val context = mock(Context::class.java)

    private fun legacyTab(icon: Int, extra: String = "") = TabsJsonHelper.getTabsFromJson(
        """{"tabs":[{"tab_id":9,"feed_group_id":42,"feed_group_name":"News","feed_group_icon":$icon$extra}]}"""
    ).single() as Tab.FeedGroupTab

    @Test
    fun missingLegacyDrawableSurvivesStartupAndResavesWithStableId() {
        val tab = legacyTab(0x7f080177)
        assertEquals(42L, tab.feedGroupId.toLong())
        assertEquals("News", tab.feedGroupName)
        assertEquals(R.drawable.ic_asterisk, tab.getTabIconRes(context))
        val saved = TabsJsonHelper.getJsonToSave(listOf(tab))
        assertFalse(saved.contains("\"feed_group_icon\""))
        assertTrue(saved.contains("\"feed_group_icon_id\":0"))
        assertEquals(tab, TabsJsonHelper.getTabsFromJson(saved).single())
        assertTrue(HomeTabGroupIconSync.apply(listOf(tab), listOf(FeedGroupEntity(42L, "News", FeedGroupIcon.NEWS))))
        assertEquals(FeedGroupIcon.NEWS.drawableResource, tab.getTabIconRes(context))
    }

    @Test
    fun recognizedLegacyIconMigratesAndStableIdsTakePrecedence() {
        val music = FeedGroupIcon.MUSIC
        val tab = legacyTab(music.drawableResource)
        val saved = TabsJsonHelper.getJsonToSave(listOf(tab))
        assertTrue(saved.contains("\"feed_group_icon_id\":${music.id}"))
        val restored = legacyTab(
            music.drawableResource,
            ""","feed_group_icon_id":${FeedGroupIcon.NEWS.id},"custom_icon_id":${FeedGroupIcon.MOVIE.id}"""
        )
        assertEquals(FeedGroupIcon.NEWS.drawableResource, restored.iconId)
        assertEquals(FeedGroupIcon.MOVIE.drawableResource, restored.getTabIconRes(context))
    }

    @Test
    fun explicitGroupNamesAreDistinctFromTheOrdinaryFeed() {
        `when`(context.getString(R.string.all)).thenReturn("All")
        `when`(context.getString(R.string.feed_group_ungrouped)).thenReturn("Ungrouped")
        `when`(context.getString(R.string.fragment_feed_title)).thenReturn("What's New")
        fun name(id: Long, saved: String) = Tab.FeedGroupTab(id, saved, Tab.DEFAULT_ICON_ID).getTabName(context)
        assertEquals("All", name(FeedGroupEntity.GROUP_ALL_ID, "Previous locale"))
        assertEquals("Ungrouped", name(FeedGroupEntity.GROUP_UNGROUPED_ID, "Previous locale"))
        assertEquals("Cinema", name(7, "Cinema"))
        assertEquals("What's New", name(7, " "))
        assertEquals("What's New", Tab.FeedTab().getTabName(context))
    }

    @Test
    fun renamedGroupUpdatesEvenWithCustomIconWithoutChangingSavedTab() {
        val tab = Tab.FeedGroupTab(42L, "News", FeedGroupIcon.NEWS.drawableResource)
        tab.setCustomIconId(FeedGroupIcon.MOVIE.id)
        val tabs = listOf<Tab>(tab)
        val saved = TabsJsonHelper.getJsonToSave(tabs)
        val groups = listOf(FeedGroupEntity(42L, "Headlines", FeedGroupIcon.NEWS))
        assertTrue(HomeTabGroupIconSync.apply(tabs, groups))
        assertEquals("Headlines", tab.getTabName(context))
        assertFalse(HomeTabGroupIconSync.apply(tabs, groups))
        assertEquals(saved, TabsJsonHelper.getJsonToSave(tabs))
        assertTrue(HomeTabGroupIconSync.apply(tabs, emptyList()))
        assertEquals("News", tab.getTabName(context))
    }

    @Test
    fun groupIconChangesFollowSourceUntilUserSelectsHomeOverride() {
        val tab = Tab.FeedGroupTab(42L, "News", FeedGroupIcon.NEWS.drawableResource)
        val tabs = listOf<Tab>(tab, Tab.FeedTab())

        assertEquals(FeedGroupIcon.NEWS.drawableResource, tab.getTabIconRes(context))
        assertTrue(
            HomeTabGroupIconSync.apply(
                tabs,
                listOf(FeedGroupEntity(42L, "News", FeedGroupIcon.MUSIC))
            )
        )
        assertEquals(FeedGroupIcon.MUSIC.drawableResource, tab.getTabIconRes(context))
        assertFalse(
            HomeTabGroupIconSync.apply(
                tabs,
                listOf(FeedGroupEntity(42L, "News", FeedGroupIcon.MUSIC))
            )
        )

        tab.setCustomIconId(FeedGroupIcon.MOVIE.id)
        assertFalse(
            HomeTabGroupIconSync.apply(
                tabs,
                listOf(FeedGroupEntity(42L, "News", FeedGroupIcon.GAMING))
            )
        )
        assertEquals(FeedGroupIcon.MOVIE.drawableResource, tab.getTabIconRes(context))

        // Resetting the manual icon immediately reveals the latest source icon.
        tab.setCustomIconId(Tab.DEFAULT_ICON_ID)
        assertEquals(FeedGroupIcon.GAMING.drawableResource, tab.getTabIconRes(context))
    }

    @Test
    fun ignoresUnrelatedGroupsAndFallsBackWhenSourceGroupDisappears() {
        val tab = Tab.FeedGroupTab(42L, "News", FeedGroupIcon.NEWS.drawableResource)

        assertFalse(
            HomeTabGroupIconSync.apply(
                listOf(tab),
                listOf(FeedGroupEntity(43L, "Other", FeedGroupIcon.FITNESS))
            )
        )
        assertEquals(FeedGroupIcon.NEWS.drawableResource, tab.getTabIconRes(context))

        assertTrue(
            HomeTabGroupIconSync.apply(
                listOf(tab),
                listOf(FeedGroupEntity(42L, "News", FeedGroupIcon.MUSIC))
            )
        )
        assertTrue(HomeTabGroupIconSync.apply(listOf(tab), emptyList()))
        assertEquals(FeedGroupIcon.NEWS.drawableResource, tab.getTabIconRes(context))
    }

    @Test
    fun explicitOverrideSurvivesTabSerialization() {
        val tab = Tab.FeedGroupTab(42L, "News", FeedGroupIcon.NEWS.drawableResource)
        tab.setCustomIconId(FeedGroupIcon.MOVIE.id)
        val serialized = TabsJsonHelper.getJsonToSave(listOf(tab))
        val restored = TabsJsonHelper.getTabsFromJson(serialized).single() as Tab.FeedGroupTab

        assertFalse(
            HomeTabGroupIconSync.apply(
                listOf(restored),
                listOf(FeedGroupEntity(42L, "News", FeedGroupIcon.GAMING))
            )
        )
        assertEquals(FeedGroupIcon.MOVIE.drawableResource, restored.getTabIconRes(context))
    }
}
