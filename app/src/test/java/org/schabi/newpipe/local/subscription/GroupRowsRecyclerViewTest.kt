/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.subscription

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.TextView
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.xwray.groupie.GroupAdapter
import com.xwray.groupie.Item
import com.xwray.groupie.viewbinding.GroupieViewHolder
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.databinding.FeedItemCarouselBinding
import org.schabi.newpipe.local.subscription.item.FeedGroupAddNewGridItem
import org.schabi.newpipe.local.subscription.item.FeedGroupAddNewItem
import org.schabi.newpipe.local.subscription.item.FeedGroupCardGridItem
import org.schabi.newpipe.local.subscription.item.FeedGroupCardItem
import org.schabi.newpipe.local.subscription.item.FeedGroupCarouselItem
import org.schabi.newpipe.local.subscription.item.FeedGroupImportGridItem
import org.schabi.newpipe.local.subscription.item.FeedGroupImportItem

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class GroupRowsRecyclerViewTest {
    private lateinit var activity: ActivityController<Activity>
    private lateinit var parent: ScrollParent
    private lateinit var recycler: GroupRowsRecyclerView
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(activity.get())

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java)
        activity.get().setTheme(R.style.LightTheme)
        activity.setup()
        preferences.edit().clear().commit()
        parent = ScrollParent(activity.get())
        activity.get().setContentView(parent)
        recycler = LayoutInflater.from(activity.get()).inflate(R.layout.feed_item_carousel, parent, false) as GroupRowsRecyclerView
        parent.addView(recycler)
    }

    @After
    fun tearDown() {
        activity.pause().stop().destroy()
    }

    @Test
    fun defaultRemainsUnlimitedAndShortListsKeepTheirNaturalHeight() {
        populate(false, 12)
        measure()
        val unlimited = recycler.measuredHeight
        assertFalse(recycler.canScrollVertically(1))
        assertFalse(recycler.isVerticalScrollBarEnabled)

        preferences.edit().putString(SubscriptionGroupRows.KEY, "3").commit()
        measure()
        assertTrue(recycler.measuredHeight < unlimited)
        assertTrue(recycler.canScrollVertically(1))
        assertTrue(recycler.isVerticalScrollBarEnabled)

        populate(false, 2)
        measure()
        val short = recycler.measuredHeight
        assertFalse(recycler.isVerticalScrollBarEnabled)
        preferences.edit().putString(SubscriptionGroupRows.KEY, "0").commit()
        measure()
        assertEquals(short, recycler.measuredHeight)
    }

    @Test
    fun listAndGridCanReachTheLastGroupWithinTheBoundedViewport() {
        preferences.edit().putString(SubscriptionGroupRows.KEY, "3").commit()
        for (grid in listOf(false, true)) {
            populate(grid, 40)
            measure()
            val height = recycler.height
            assertTrue(recycler.canScrollVertically(1))
            recycler.scrollBy(0, 100_000)
            assertFalse(recycler.canScrollVertically(1))
            assertTrue(recycler.canScrollVertically(-1))
            assertEquals(40, (recycler.layoutManager as LinearLayoutManager).findLastVisibleItemPosition())
            assertEquals(height, recycler.height)
        }
    }

    @Test
    fun gridRecalculatesForColumnsWidthAndChangedTitles() {
        preferences.edit().putString(SubscriptionGroupRows.KEY, "2").commit()
        val adapter = populate(true, 30)
        measure(480)
        (recycler.layoutManager as GridLayoutManager).spanCount = 1
        measure(200)
        val singleColumnHeight = recycler.height
        assertTrue(recycler.height > 0)
        assertTrue(recycler.canScrollVertically(1))
        adapter.update(listOf(FeedGroupAddNewGridItem()) + (1..30).map { FeedGroupCardGridItem(it.toLong(), "A longer group title spanning several words $it", FeedGroupIcon.EDUCATION) })
        measure(200)
        assertTrue(recycler.height >= singleColumnHeight)
        recycler.layoutDirection = View.LAYOUT_DIRECTION_RTL
        measure(200)
        assertTrue(recycler.canScrollVertically(1))
    }

    @Test
    fun enlargedTextUsesMeasuredRowHeightsInBothLayouts() {
        preferences.edit().putString(SubscriptionGroupRows.KEY, "2").commit()
        for (grid in listOf(false, true)) {
            populate(grid, 30)
            measure(320)
            val normalHeight = recycler.height
            val configuration = Configuration(activity.get().resources.configuration).apply { fontScale = 2f }
            val largeContext = ContextThemeWrapper(activity.get().createConfigurationContext(configuration), R.style.LightTheme)
            parent.removeView(recycler)
            recycler = GroupRowsRecyclerView(largeContext)
            parent.addView(recycler)
            populate(grid, 30)
            measure(320)
            assertTrue(recycler.height >= normalHeight)
            assertTrue(recycler.canScrollVertically(1))
            assertCompleteRows(2)
            parent.removeView(recycler)
            recycler = GroupRowsRecyclerView(activity.get())
            parent.addView(recycler)
        }
    }

    @Test
    fun theGridCapIncludesBothShortcutHeightsAndCompleteVisibleRows() {
        preferences.edit().putString(SubscriptionGroupRows.KEY, "2").commit()
        val adapter = populate(true, 30)
        adapter.add(1, FeedGroupImportGridItem())
        measure(360)
        assertCompleteRows(2)
        assertTrue(recycler.canScrollVertically(1))
    }

    @Test
    fun gesturesAreReleasedToTheOuterListAtTheInnerBoundary() {
        preferences.edit().putString(SubscriptionGroupRows.KEY, "2").commit()
        populate(false, 30)
        measure()
        touch(MotionEvent.ACTION_DOWN, 80f)
        touch(MotionEvent.ACTION_MOVE, 30f)
        assertTrue(parent.disallowed)
        touch(MotionEvent.ACTION_UP, 30f)

        recycler.scrollBy(0, 100_000)
        touch(MotionEvent.ACTION_DOWN, 80f)
        touch(MotionEvent.ACTION_MOVE, 30f)
        assertFalse(parent.disallowed)
        touch(MotionEvent.ACTION_CANCEL, 30f)
    }

    @Test
    fun consumingTheLastPixelsOfASwipeReleasesTheOuterListImmediately() {
        preferences.edit().putString(SubscriptionGroupRows.KEY, "2").commit()
        populate(false, 30)
        measure()
        recycler.scrollBy(0, 100_000)
        recycler.scrollBy(0, -20)
        assertTrue(recycler.canScrollVertically(1))
        touch(MotionEvent.ACTION_DOWN, 100f)
        touch(MotionEvent.ACTION_MOVE, 0f)
        // Intercepting the card's gesture starts dragging at this position; a later MOVE
        // supplies the scroll delta that consumes the remaining pixels.
        assertEquals(RecyclerView.SCROLL_STATE_DRAGGING, recycler.scrollState)
        assertTrue(recycler.canScrollVertically(1))
        assertTrue(parent.disallowed)
        touch(MotionEvent.ACTION_MOVE, -100f)
        assertFalse(recycler.canScrollVertically(1))
        assertFalse("RecyclerView must not reclaim the gesture after reaching its edge", parent.disallowed)
        touch(MotionEvent.ACTION_CANCEL, -100f)
    }

    @Test
    fun horizontalGesturesAndCancellationAreReleasedToTheParent() {
        preferences.edit().putString(SubscriptionGroupRows.KEY, "2").commit()
        populate(false, 30)
        measure()
        touch(MotionEvent.ACTION_DOWN, 100f, 20f)
        touch(MotionEvent.ACTION_MOVE, 98f, 150f)
        assertFalse(parent.disallowed)
        touch(MotionEvent.ACTION_CANCEL, 98f, 150f)
        assertFalse(parent.disallowed)
    }

    @Test
    fun accessibilityExposesTheAvailableScrollDirections() {
        preferences.edit().putString(SubscriptionGroupRows.KEY, "2").commit()
        populate(false, 30)
        measure()
        val start = recycler.createAccessibilityNodeInfo()
        assertTrue(start.isScrollable)
        assertTrue(start.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD })
        recycler.scrollBy(0, 100_000)
        val end = recycler.createAccessibilityNodeInfo()
        assertTrue(end.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD })
        assertFalse(end.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD })
    }

    @Test
    fun rebindingUnchangedGroupLayoutPreservesItsScrollPosition() {
        preferences.edit().putString(SubscriptionGroupRows.KEY, "2").commit()
        val adapter = populate(false, 30)
        val item = FeedGroupCarouselItem(adapter, true)
        val binding = FeedItemCarouselBinding.bind(recycler)
        item.bind(binding, 0)
        measure()
        recycler.scrollBy(0, 500)
        val manager = recycler.layoutManager as LinearLayoutManager
        val position = manager.findFirstVisibleItemPosition()
        assertTrue(position > 0)
        item.bind(binding, 0, mutableListOf(FeedGroupCarouselItem.PAYLOAD_UPDATE_LIST_VIEW_MODE))
        measure()
        assertSame(manager, recycler.layoutManager)
        assertEquals(position, manager.findFirstVisibleItemPosition())
    }

    @Test
    fun savingASnapshotDoesNotRewindALaterFullBind() {
        preferences.edit().putString(SubscriptionGroupRows.KEY, "2").commit()
        val adapter = populate(false, 30)
        val item = FeedGroupCarouselItem(adapter, true)
        val binding = FeedItemCarouselBinding.bind(recycler)
        item.bind(binding, 0)
        measure()
        recycler.scrollBy(0, 400)
        assertNotNull(item.onSaveInstanceState())
        recycler.scrollBy(0, 400)
        val manager = recycler.layoutManager as LinearLayoutManager
        val position = manager.findFirstVisibleItemPosition()
        val offset = manager.findViewByPosition(position)!!.top
        item.bind(binding, 0)
        measure()
        assertEquals(position, manager.findFirstVisibleItemPosition())
        assertEquals(offset, manager.findViewByPosition(position)!!.top)
    }

    @Test
    fun recyclingAndRebindingTheCarouselRestoresItsInnerScrollAnchor() {
        preferences.edit().putString(SubscriptionGroupRows.KEY, "2").commit()
        val adapter = populate(false, 30)
        val item = FeedGroupCarouselItem(adapter, true)
        val binding = FeedItemCarouselBinding.bind(recycler)
        item.bind(binding, 0)
        measure()
        recycler.scrollBy(0, 500)
        val manager = recycler.layoutManager as LinearLayoutManager
        val position = manager.findFirstVisibleItemPosition()
        val offset = manager.findViewByPosition(position)!!.top
        item.unbind(GroupieViewHolder(binding))
        parent.removeView(recycler)
        recycler = LayoutInflater.from(activity.get()).inflate(R.layout.feed_item_carousel, parent, false) as GroupRowsRecyclerView
        parent.addView(recycler)
        item.bind(FeedItemCarouselBinding.bind(recycler), 0)
        measure()
        val replacement = recycler.layoutManager as LinearLayoutManager
        assertEquals(position, replacement.findFirstVisibleItemPosition())
        assertEquals(offset, replacement.findViewByPosition(position)!!.top)
    }

    @Test
    fun classicCardsStayInOneCompleteRowWithLargeTextRtlAndAnyRowLimit() {
        for (scale in listOf(1f, 2f)) {
            for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) {
                val configuration = Configuration(activity.get().resources.configuration).apply { fontScale = scale }
                val context = ContextThemeWrapper(activity.get().createConfigurationContext(configuration), R.style.LightTheme)
                replaceRecycler(context, direction)
                val adapter = GroupAdapter<GroupieViewHolder<FeedItemCarouselBinding>>().apply { addAll(carouselItems()) }
                FeedGroupCarouselItem(adapter, false).bind(FeedItemCarouselBinding.bind(recycler), 0)
                val width = dp(320)
                measure(width)
                val height = recycler.height
                val forward = if (direction == View.LAYOUT_DIRECTION_RTL) -1 else 1
                assertTrue(recycler.canScrollHorizontally(forward))
                assertFalse(recycler.canScrollHorizontally(-forward))
                assertTrue(recycler.isHorizontalScrollBarEnabled)

                for (rows in listOf("1", "3", "0")) {
                    preferences.edit().putString(SubscriptionGroupRows.KEY, rows).commit()
                    measure(width)
                    assertEquals("Vertical row limits must not change the horizontal panel", height, recycler.height)
                    assertCompleteHorizontalCards()
                }
                recycler.scrollToPosition(5)
                measure(width)
                assertCompleteHorizontalCards()
                recycler.scrollBy(forward * 100_000, 0)
                assertNotNull(recycler.findViewHolderForAdapterPosition(adapter.itemCount - 1))
                assertFalse(recycler.canScrollHorizontally(forward))
                assertTrue(recycler.canScrollHorizontally(-forward))
                assertEquals(height, recycler.height)
                assertCompleteHorizontalCards()
            }
        }
    }

    @Test
    fun classicHorizontalDragsScrollCardsAndVerticalDragsRemainAvailableToTheParent() {
        preferences.edit().putString(SubscriptionGroupRows.KEY, "2").commit()
        val adapter = GroupAdapter<GroupieViewHolder<FeedItemCarouselBinding>>().apply { addAll(carouselItems()) }
        FeedGroupCarouselItem(adapter, false).bind(FeedItemCarouselBinding.bind(recycler), 0)
        measure()
        val start = recycler.createAccessibilityNodeInfo()
        assertTrue(start.isScrollable)
        assertTrue(start.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD })

        val y = recycler.height / 2f
        touch(MotionEvent.ACTION_DOWN, y, 300f)
        touch(MotionEvent.ACTION_MOVE, y + 1, 180f)
        touch(MotionEvent.ACTION_MOVE, y + 2, 60f)
        assertEquals(RecyclerView.SCROLL_STATE_DRAGGING, recycler.scrollState)
        assertTrue(parent.disallowed)
        assertTrue("The swipe must move cards, not only intercept their clicks", recycler.canScrollHorizontally(-1))
        touch(MotionEvent.ACTION_CANCEL, y + 2, 60f)
        assertFalse(parent.disallowed)

        val anchor = horizontalAnchor()
        touch(MotionEvent.ACTION_DOWN, y, 150f)
        touch(MotionEvent.ACTION_MOVE, y - 40, 151f)
        touch(MotionEvent.ACTION_MOVE, y - 80, 152f)
        assertFalse(parent.disallowed)
        assertEquals(anchor, horizontalAnchor())
        touch(MotionEvent.ACTION_CANCEL, y - 80, 152f)

        recycler.scrollBy(100_000, 0)
        val end = recycler.createAccessibilityNodeInfo()
        assertTrue(end.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD })
        assertFalse(end.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD })
    }

    @Test
    fun horizontalAnchorSurvivesPayloadsSnapshotsAndRecyclingInBothDirections() {
        for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) {
            replaceRecycler(activity.get(), direction)
            val adapter = GroupAdapter<GroupieViewHolder<FeedItemCarouselBinding>>().apply { addAll(carouselItems()) }
            val item = FeedGroupCarouselItem(adapter, false)
            val binding = FeedItemCarouselBinding.bind(recycler)
            item.bind(binding, 0)
            measure()
            val forward = if (direction == View.LAYOUT_DIRECTION_RTL) -1 else 1
            recycler.scrollBy(forward * dp(400), 0)
            assertNotNull(item.onSaveInstanceState())
            recycler.scrollBy(forward * dp(300), 0)
            val anchor = horizontalAnchor()
            assertTrue(anchor.first > 0)
            val manager = recycler.layoutManager
            item.bind(binding, 0, mutableListOf(FeedGroupCarouselItem.PAYLOAD_UPDATE_GRID_COLUMNS, FeedGroupCarouselItem.PAYLOAD_UPDATE_ACTIONS_STYLE))
            measure()
            assertSame(manager, recycler.layoutManager)
            assertEquals(anchor, horizontalAnchor())
            item.bind(binding, 0)
            measure()
            assertEquals("Saving an earlier snapshot must not rewind a full bind", anchor, horizontalAnchor())

            item.unbind(GroupieViewHolder(binding))
            replaceRecycler(activity.get(), direction)
            item.bind(FeedItemCarouselBinding.bind(recycler), 0)
            measure()
            assertEquals(anchor, horizontalAnchor())
        }
    }

    @Test
    fun switchingClassicFloatingAndListLayoutsRestoresFullColumnWidths() {
        preferences.edit().putString(SubscriptionGroupRows.KEY, "2").commit()
        for ((widthDp, columns) in listOf(360 to 3, 600 to 2)) {
            replaceRecycler(activity.get(), View.LAYOUT_DIRECTION_LTR)
            SubscriptionGridColumns.set(activity.get(), columns)
            val adapter = GroupAdapter<GroupieViewHolder<FeedItemCarouselBinding>>().apply { addAll(carouselItems()) }
            val item = FeedGroupCarouselItem(adapter, false)
            val binding = FeedItemCarouselBinding.bind(recycler)
            val width = dp(widthDp)
            item.bind(binding, 0)
            measure(width)
            val horizontalHeight = recycler.height
            assertCompleteHorizontalCards()

            item.classicMode = false
            item.bind(binding, 0, mutableListOf(FeedGroupCarouselItem.PAYLOAD_UPDATE_ACTIONS_STYLE))
            measure(width)
            val grid = recycler.layoutManager as GridLayoutManager
            assertEquals(columns, grid.spanCount)
            assertCompleteRows(2)
            assertTrue(recycler.canScrollVertically(1))
            assertFalse(recycler.canScrollHorizontally(1))
            for (index in 0 until recycler.childCount) {
                val bounds = Rect()
                grid.getDecoratedBoundsWithMargins(recycler.getChildAt(index), bounds)
                assertEquals("Reused horizontal cards must fill their grid columns", width / columns, bounds.width())
            }

            // Reuse holders that already have grid LayoutParams through a round trip.
            item.classicMode = true
            item.bind(binding, 0, mutableListOf(FeedGroupCarouselItem.PAYLOAD_UPDATE_ACTIONS_STYLE))
            measure(width)
            assertCompleteHorizontalCards()
            item.classicMode = false
            item.bind(binding, 0, mutableListOf(FeedGroupCarouselItem.PAYLOAD_UPDATE_ACTIONS_STYLE))
            measure(width)
            assertCompleteRows(2)

            item.listViewMode = true
            adapter.update(carouselItems(listMode = true))
            item.bind(binding, 0, mutableListOf(FeedGroupCarouselItem.PAYLOAD_UPDATE_LIST_VIEW_MODE))
            measure(width)
            val list = recycler.layoutManager as LinearLayoutManager
            assertFalse(list is GridLayoutManager)
            assertEquals(LinearLayoutManager.VERTICAL, list.orientation)
            val first = Rect()
            list.getDecoratedBoundsWithMargins(recycler.getChildAt(0), first)
            assertEquals(width, first.width())
            item.classicMode = true
            item.bind(binding, 0, mutableListOf(FeedGroupCarouselItem.PAYLOAD_UPDATE_ACTIONS_STYLE))
            measure(width)
            assertSame("Classic actions must preserve an explicit list layout", list, recycler.layoutManager)

            item.listViewMode = false
            adapter.update(carouselItems())
            item.bind(binding, 0, mutableListOf(FeedGroupCarouselItem.PAYLOAD_UPDATE_LIST_VIEW_MODE))
            measure(width)
            assertEquals(horizontalHeight, recycler.height)
            assertCompleteHorizontalCards()
        }
    }

    @Test
    fun explicitGroupLayoutsKeepTheirManagersAndScrollPositionsWhenActionStyleChanges() {
        preferences.edit().putString(SubscriptionGroupRows.KEY, "2").commit()
        SubscriptionGridColumns.set(activity.get(), 3)
        for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) {
            for (layout in SubscriptionGroupLayout.entries) {
                replaceRecycler(activity.get(), direction)
                val listMode = layout == SubscriptionGroupLayout.LIST
                val adapter = GroupAdapter<GroupieViewHolder<FeedItemCarouselBinding>>().apply { addAll(carouselItems(listMode)) }
                val item = FeedGroupCarouselItem(adapter, listMode).apply { groupLayout = layout }
                val binding = FeedItemCarouselBinding.bind(recycler)
                item.bind(binding, 0)
                measure(dp(360))
                val manager = recycler.layoutManager as LinearLayoutManager
                when (layout) {
                    SubscriptionGroupLayout.HORIZONTAL -> {
                        assertEquals(LinearLayoutManager.HORIZONTAL, manager.orientation)
                        assertCompleteHorizontalCards()
                        recycler.scrollBy(if (direction == View.LAYOUT_DIRECTION_RTL) -dp(400) else dp(400), 0)
                    }

                    SubscriptionGroupLayout.GRID -> {
                        assertEquals(3, (manager as GridLayoutManager).spanCount)
                        assertCompleteRows(2)
                        recycler.scrollBy(0, dp(200))
                    }

                    SubscriptionGroupLayout.LIST -> {
                        assertFalse(manager is GridLayoutManager)
                        assertEquals(LinearLayoutManager.VERTICAL, manager.orientation)
                        assertCompleteRows(2)
                        recycler.scrollBy(0, dp(200))
                    }
                }
                val anchor = manager.findFirstVisibleItemPosition()
                assertTrue(anchor > 0)
                for (classic in listOf(false, true)) {
                    item.classicMode = classic
                    item.bind(binding, 0, mutableListOf(FeedGroupCarouselItem.PAYLOAD_UPDATE_ACTIONS_STYLE))
                    measure(dp(360))
                    assertSame(manager, recycler.layoutManager)
                    assertEquals(anchor, manager.findFirstVisibleItemPosition())
                    assertEquals(layout == SubscriptionGroupLayout.HORIZONTAL, recycler.isHorizontalScrollBarEnabled)
                }
            }
        }
    }

    @Test
    fun explicitLayoutChangesKeepThePreviouslyVisibleGroupInView() {
        preferences.edit().putString(SubscriptionGroupRows.KEY, "2").commit()
        SubscriptionGridColumns.set(activity.get(), 3)
        val adapter = GroupAdapter<GroupieViewHolder<FeedItemCarouselBinding>>().apply { addAll(carouselItems()) }
        val item = FeedGroupCarouselItem(adapter, false).apply { groupLayout = SubscriptionGroupLayout.HORIZONTAL }
        val binding = FeedItemCarouselBinding.bind(recycler)
        item.bind(binding, 0)
        measure(dp(360))
        recycler.scrollBy(dp(600), 0)
        for (layout in listOf(SubscriptionGroupLayout.GRID, SubscriptionGroupLayout.LIST, SubscriptionGroupLayout.HORIZONTAL)) {
            val previous = recycler.layoutManager as LinearLayoutManager
            val anchor = previous.findFirstVisibleItemPosition()
            assertTrue(anchor > 0)
            val savedState = item.onSaveInstanceState()
            item.groupLayout = layout
            item.listViewMode = layout == SubscriptionGroupLayout.LIST
            adapter.update(carouselItems(item.listViewMode))
            item.onRestoreInstanceState(savedState)
            item.bind(binding, 0, mutableListOf(FeedGroupCarouselItem.PAYLOAD_UPDATE_LIST_VIEW_MODE))
            measure(dp(360))
            val next = recycler.layoutManager as LinearLayoutManager
            assertTrue("The previous group must remain visible after choosing $layout", anchor in next.findFirstVisibleItemPosition()..next.findLastVisibleItemPosition())
        }
    }

    @Test
    fun malformedPreferencesFallBackToTheExistingUnlimitedLayout() {
        for (value in listOf("-1", "11", "invalid")) {
            preferences.edit().putString(SubscriptionGroupRows.KEY, value).commit()
            assertEquals(SubscriptionGroupRows.UNLIMITED, SubscriptionGroupRows.get(activity.get()))
        }
    }

    private fun carouselItems(listMode: Boolean = false): List<Item<*>> = buildList {
        add(if (listMode) FeedGroupAddNewItem() else FeedGroupAddNewGridItem())
        add(if (listMode) FeedGroupImportItem() else FeedGroupImportGridItem())
        val groups = listOf(FeedGroupEntity.GROUP_ALL_ID to "All") +
            (1..12).map { it.toLong() to "A longer channel group title $it" } +
            (FeedGroupEntity.GROUP_UNGROUPED_ID to "Ungrouped")
        groups.forEach { (id, name) ->
            add(if (listMode) FeedGroupCardItem(id, name, FeedGroupIcon.EDUCATION) else FeedGroupCardGridItem(id, name, FeedGroupIcon.EDUCATION))
        }
    }

    private fun replaceRecycler(context: Context, direction: Int) {
        parent.removeView(recycler)
        recycler = LayoutInflater.from(context).inflate(R.layout.feed_item_carousel, parent, false) as GroupRowsRecyclerView
        recycler.layoutDirection = direction
        parent.addView(recycler)
    }

    private fun assertCompleteHorizontalCards() {
        assertFalse(recycler.canScrollVertically(-1))
        assertFalse(recycler.canScrollVertically(1))
        assertFalse(recycler.isVerticalScrollBarEnabled)
        assertTrue(recycler.childCount > 0)
        val top = recycler.getChildAt(0).top
        val height = recycler.getChildAt(0).height
        for (index in 0 until recycler.childCount) {
            val card = recycler.getChildAt(index) as ViewGroup
            assertEquals(top, card.top)
            assertEquals(height, card.height)
            assertEquals(dp(112), card.width)
            assertTrue(card.top >= recycler.paddingTop)
            assertTrue(card.bottom <= recycler.height - recycler.paddingBottom)
            val content = card.getChildAt(0) as ViewGroup
            val icon = content.getChildAt(0)
            val title = content.getChildAt(1) as TextView
            assertTrue("Group icons must keep their full height", icon.height >= dp(36))
            val bounds = Rect()
            title.getDrawingRect(bounds)
            card.offsetDescendantRectToMyCoords(title, bounds)
            assertTrue("The complete label must fit inside its card", Rect(0, 0, card.width, card.height).contains(bounds))
            val text = requireNotNull(title.layout)
            assertTrue("Visible text lines must not be clipped vertically", title.height - title.compoundPaddingTop - title.compoundPaddingBottom >= text.getLineBottom(text.lineCount - 1))
        }
    }

    private fun horizontalAnchor(): Pair<Int, Int> {
        val manager = recycler.layoutManager as LinearLayoutManager
        val position = manager.findFirstVisibleItemPosition()
        val bounds = Rect()
        manager.getDecoratedBoundsWithMargins(requireNotNull(manager.findViewByPosition(position)), bounds)
        return position to if (recycler.layoutDirection == View.LAYOUT_DIRECTION_RTL) recycler.width - bounds.right else bounds.left
    }

    private fun dp(value: Int) = (value * recycler.resources.displayMetrics.density).roundToInt()

    private fun populate(grid: Boolean, count: Int): GroupAdapter<GroupieViewHolder<FeedItemCarouselBinding>> {
        val adapter = GroupAdapter<GroupieViewHolder<FeedItemCarouselBinding>>()
        if (grid) {
            adapter.add(FeedGroupAddNewGridItem())
            adapter.addAll((1..count).map { FeedGroupCardGridItem(it.toLong(), "Group $it", FeedGroupIcon.EDUCATION) })
        } else {
            adapter.add(FeedGroupAddNewItem())
            adapter.addAll((1..count).map { FeedGroupCardItem(it.toLong(), "Group $it", FeedGroupIcon.EDUCATION) })
        }
        recycler.layoutManager = if (grid) GridLayoutManager(activity.get(), 3) else LinearLayoutManager(activity.get())
        recycler.adapter = adapter
        return adapter
    }

    private fun measure(width: Int = 360) {
        recycler.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        recycler.layout(0, 0, recycler.measuredWidth, recycler.measuredHeight)
    }

    private fun assertCompleteRows(rows: Int) {
        val manager = recycler.layoutManager as LinearLayoutManager
        val columns = (manager as? GridLayoutManager)?.spanCount ?: 1
        val last = requireNotNull(manager.findViewByPosition(rows * columns - 1))
        val bounds = Rect()
        manager.getDecoratedBoundsWithMargins(last, bounds)
        assertEquals("The cap must fit full measured rows, including margins", recycler.height - recycler.paddingBottom, bounds.bottom)
    }

    private fun touch(action: Int, y: Float, x: Float = 20f) {
        val event = MotionEvent.obtain(0, 20, action, x, y, 0)
        recycler.dispatchTouchEvent(event)
        event.recycle()
    }

    private class ScrollParent(context: Context) : FrameLayout(context) {
        var disallowed = false
        override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
            disallowed = disallowIntercept
            super.requestDisallowInterceptTouchEvent(disallowIntercept)
        }
    }
}
