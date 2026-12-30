/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.feed

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.view.menu.MenuItemImpl
import androidx.appcompat.widget.Toolbar
import androidx.core.view.children
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onData
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt
import org.hamcrest.Matcher
import org.hamcrest.Matchers.anything
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.databinding.FragmentFeedBinding
import org.schabi.newpipe.settings.SettingsActivity
import org.schabi.newpipe.testUtil.TestDatabase
import org.schabi.newpipe.util.StreamFilterControls

@RunWith(AndroidJUnit4::class)
class FeedFilterControlsLayoutTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun contentAndCombinedWatchDownloadRowsRemainInsideTheCompleteHeader() {
        instrumentation.runOnMainSync {
            cases().forEach { case ->
                val fixture = createFeed(case)
                measure(fixture)
                assertFilterRowsFit(fixture)
                savePreview(fixture, case.name)
            }
        }
    }

    @Test
    fun restoredWatchAndDownloadedSelectionsRemainVisibleThroughTheSharedScrollRow() {
        instrumentation.runOnMainSync {
            cases().forEach { case ->
                for (downloaded in listOf(false, true)) {
                    val selection = if (downloaded) "UPCOMING,WATCHED,DOWNLOADED" else "UPCOMING,WATCHED"
                    val fixture = createFeed(case, selection)
                    measure(fixture)
                    val filters = fixture.binding.listControls.streamFilterChips
                    assertFilterRowsFit(fixture)
                    assertChipRevealed(filters.streamFilterScroll, filters.filterUpcoming)
                    assertChipRevealed(filters.watchFilterScroll, if (downloaded) filters.filterDownloaded else filters.filterWatched)
                    if (downloaded) savePreview(fixture, "${case.name}-downloaded")
                }
            }
        }
    }

    @Test
    fun refreshProgressAndFiltersOccupySeparateRows() {
        instrumentation.runOnMainSync {
            cases().forEach { case ->
                val fixture = createFeed(case)
                val binding = fixture.binding
                measure(fixture)
                assertFilterRowsFit(fixture)
                val filtersHeight = binding.feedControlsRow.height

                binding.refreshProgressContainer.visibility = View.VISIBLE
                binding.cancelRefreshButton.visibility = View.VISIBLE
                FeedQuickFilterControls.update(binding, fixture.state)
                binding.loadingProgressText.text = "38 / 100"
                binding.loadingChannelText.text = "A channel currently being refreshed"
                binding.feedRefreshProgressBar.max = 100
                binding.feedRefreshProgressBar.progress = 38
                measure(fixture)

                assertContained(binding.feedControlsRow, binding.refreshProgressContainer)
                assertContained(binding.feedControlsRow, binding.cancelRefreshButton)
                assertContained(binding.feedHeader, binding.feedControlsRow)
                assertTextFits(binding.loadingProgressText)
                assertTextFits(binding.loadingChannelText)
                assertFilterRowsFit(fixture)
                val cancel = bounds(binding.feedControlsRow, binding.cancelRefreshButton)
                val progress = bounds(binding.feedControlsRow, binding.refreshProgressContainer)
                val filters = bounds(binding.feedControlsRow, binding.listControls.root)
                assertTrue(cancel.height() >= dp(binding.root.context, 48))
                assertTrue(progress.bottom <= filters.top && cancel.bottom <= filters.top)
                assertEquals(filtersHeight, filters.height())
                assertTrue(binding.feedControlsRow.height >= filtersHeight + cancel.height())

                binding.refreshProgressContainer.visibility = View.GONE
                binding.cancelRefreshButton.visibility = View.GONE
                FeedQuickFilterControls.update(binding, fixture.state)
                measure(fixture)
                assertFilterRowsFit(fixture)
                assertEquals("Ending refresh must restore the complete filter header", filtersHeight, binding.feedControlsRow.height)
            }
        }
    }

    @Test
    fun collapsedAndBypassedFiltersStayCompactThroughRefreshWithoutLosingSelections() {
        instrumentation.runOnMainSync {
            cases().forEach { case ->
                val fixture = createFeed(case, "UPCOMING,WATCHED,DOWNLOADED")
                val binding = fixture.binding
                measure(fixture)
                val expandedHeight = binding.feedControlsRow.height
                binding.listControls.historyQuickFiltersExpand.performClick()
                binding.listControls.historyQuickFiltersEnabled.performClick()
                measure(fixture)
                assertTrue(fixture.state.collapsed)
                assertFalse(fixture.state.enabled)
                assertEquals(View.GONE, binding.listControls.streamFilterChips.root.visibility)
                assertTrue(binding.feedControlsRow.height < expandedHeight)
                assertFilterHeaderFits(fixture)
                val collapsedHeight = binding.feedControlsRow.height

                binding.refreshProgressContainer.visibility = View.VISIBLE
                binding.cancelRefreshButton.visibility = View.VISIBLE
                FeedQuickFilterControls.update(binding, fixture.state)
                measure(fixture)
                assertEquals(View.VISIBLE, binding.listControls.root.visibility)
                assertEquals(View.GONE, binding.listControls.streamFilterChips.root.visibility)
                assertFilterHeaderFits(fixture)
                binding.refreshProgressContainer.visibility = View.GONE
                binding.cancelRefreshButton.visibility = View.GONE
                FeedQuickFilterControls.update(binding, fixture.state)
                measure(fixture)
                assertEquals(collapsedHeight, binding.feedControlsRow.height)
                assertEquals(View.GONE, binding.listControls.streamFilterChips.root.visibility)
                assertFalse(binding.listControls.historyQuickFiltersEnabled.isChecked)
                assertFilterHeaderFits(fixture)
                savePreview(fixture, "${case.name}-collapsed-off")

                binding.listControls.historyQuickFiltersExpand.performClick()
                measure(fixture)
                listOf(binding.listControls.streamFilterChips.filterUpcoming, binding.listControls.streamFilterChips.filterWatched, binding.listControls.streamFilterChips.filterDownloaded).forEach {
                    assertTrue(it.isChecked)
                    assertFalse(it.isEnabled)
                }
                binding.listControls.historyQuickFiltersEnabled.performClick()
                measure(fixture)
                assertFilterRowsFit(fixture)
                assertEquals("UPCOMING,WATCHED,DOWNLOADED", fixture.state.selection("UPCOMING,WATCHED,DOWNLOADED").encode())
            }
        }
    }

    @SuppressLint("RestrictedApi")
    @Test(timeout = 60_000)
    fun feedOptionsStayInOverflowAndKeepDateControlsReachableWithoutChangingChipFilters() {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val booleanValues = mapOf(
            R.string.feed_show_watched_items_key to false,
            R.string.feed_show_partially_watched_items_key to true,
            R.string.feed_show_future_items_key to false,
            R.string.feed_show_live_items_key to false,
            R.string.feed_show_video_items_key to true,
            R.string.feed_show_shorts_items_key to false,
            R.string.feed_show_members_only_items_key to false,
            R.string.hide_members_only_videos_key to true
        ).mapKeys { context.getString(it.key) }
        val dateKey = context.getString(R.string.feed_date_filter_epoch_day_key)
        val filterKey = FeedFragment.streamFilterPreferenceKey(FeedGroupEntity.GROUP_ALL_ID)
        val keys = booleanValues.keys + dateKey + filterKey
        val savedPreferences = keys.associateWith { preferences.all[it] }
        val database = TestDatabase.createReplacingNewPipeDatabase()
        try {
            preferences.edit().apply {
                booleanValues.forEach { (key, value) -> putBoolean(key, value) }
                putLong(dateKey, LocalDate.of(2026, 11, 15).toEpochDay())
                putString(filterKey, "UNWATCHED,VIDEOS,DOWNLOADED")
            }.commit()
            val configuredPreferences = keys.associateWith { preferences.all[it] }
            ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
                lateinit var toolbar: Toolbar
                scenario.onActivity { activity ->
                    val fragment = FeedFragment()
                    activity.supportFragmentManager.beginTransaction()
                        .replace(R.id.settings_fragment_holder, fragment).commitNow()
                    toolbar = Toolbar(activity)
                    toolbar.inflateMenu(R.menu.menu_feed_fragment)
                    val options = toolbar.menu.findItem(R.id.menu_item_feed_toggle_played_items) as MenuItemImpl
                    assertEquals(activity.getString(R.string.feed_options_title), options.title.toString())
                    assertFalse("Feed options must not request toolbar space", options.requestsActionButton())
                    assertFalse("Feed options must not require a toolbar action", options.requiresActionButton())
                    assertNull("The old eye icon must not remain on Feed options", options.icon)
                    toolbar.setOnMenuItemClickListener(fragment::onOptionsItemSelected)
                    toolbar.menu.performIdentifierAction(options.itemId, 0)
                }
                onView(withText(R.string.feed_default_visibility_title)).inRoot(isDialog()).check(matches(isDisplayed()))
                var footerPosition = -1
                onView(isAssignableFrom(ListView::class.java)).inRoot(isDialog()).check { view, error ->
                    if (error != null) throw error
                    val choices = view as ListView
                    assertEquals("Date controls must share the list's scrolling surface", 1, choices.footerViewsCount)
                    footerPosition = choices.adapter.count - 1
                    assertNull("The footer must not act as a visibility choice", choices.adapter.getItem(footerPosition))
                    assertFalse(choices.adapter.isEnabled(footerPosition))
                    val titles = (0 until choices.adapter.count).mapNotNull { choices.adapter.getItem(it)?.toString() }
                    listOf(
                        R.string.feed_show_watched,
                        R.string.feed_show_partially_watched,
                        R.string.feed_show_upcoming,
                        R.string.channel_tab_livestreams,
                        R.string.videos_string,
                        R.string.channel_tab_shorts,
                        R.string.members_only
                    ).forEach { title ->
                        assertTrue("Existing visibility choice must remain available: ${context.getString(title)}", context.getString(title) in titles)
                    }
                    assertFalse(choices.isItemChecked(titles.indexOf(context.getString(R.string.feed_show_watched))))
                    assertTrue(choices.isItemChecked(titles.indexOf(context.getString(R.string.feed_show_partially_watched))))
                    assertFalse(choices.isItemChecked(titles.indexOf(context.getString(R.string.members_only))))
                }
                footerChild(footerPosition, context.getString(R.string.feed_default_visibility_help, context.getString(R.string.filter_all_visible)))
                    .check(matches(isDisplayed()))
                clearDateFromFooter(footerPosition)
                onView(withText(R.string.cancel)).inRoot(isDialog()).perform(click())
                assertEquals("Cancelling a date edit must retain saved filters and limits", configuredPreferences, keys.associateWith { preferences.all[it] })

                scenario.onActivity {
                    toolbar.menu.performIdentifierAction(R.id.menu_item_feed_toggle_played_items, 0)
                }
                onView(withText(R.string.feed_default_visibility_title)).inRoot(isDialog()).check(matches(isDisplayed()))
                clearDateFromFooter(footerPosition)
                onView(withText(R.string.ok)).inRoot(isDialog()).perform(click())
                assertFalse("Confirming Clear must remove the publication cutoff", preferences.contains(dateKey))
                assertEquals("Changing the cutoff must retain the selected chip filters", configuredPreferences[filterKey], preferences.getString(filterKey, null))
                assertEquals("The footer must not alter other visibility preferences", configuredPreferences + (dateKey to null), keys.associateWith { preferences.all[it] })
            }
        } finally {
            TestDatabase.closeReplacingNewPipeDatabase(database)
            preferences.edit().apply {
                savedPreferences.forEach { (key, value) ->
                    when (value) {
                        is Boolean -> putBoolean(key, value)
                        is Long -> putLong(key, value)
                        is String -> putString(key, value)
                        else -> remove(key)
                    }
                }
            }.commit()
        }
    }

    private fun clearDateFromFooter(position: Int) {
        footerChild(position, context.getString(R.string.feed_date_filter_clear))
            .perform(scrollFooterChildIntoView())
            .check(matches(isDisplayed()))
            .check { view, error ->
                if (error != null) throw error
                assertTrue("The reachable Clear button must retain its measured height", view.height > 0)
            }
            .perform(click())
        footerChild(position, context.getString(R.string.feed_date_filter))
            .check(matches(isDisplayed()))
            .check { view, error ->
                if (error != null) throw error
                assertTrue("The date picker must remain available after clearing the cutoff", view.height > 0)
            }
    }

    private fun scrollFooterChildIntoView() = object : ViewAction {
        override fun getConstraints(): Matcher<View> = isDescendantOfA(isAssignableFrom(ListView::class.java))

        override fun getDescription() = "scroll the footer control into view without flinging"

        override fun perform(uiController: UiController, view: View) {
            // Loading a footer can leave its last button clipped. A fast swipe can leave Android's
            // fling or edge stretch consuming the next tap, so reveal the control synchronously.
            val bounds = Rect()
            view.getDrawingRect(bounds)
            view.requestRectangleOnScreen(bounds, true)
            uiController.loopMainThreadUntilIdle()
        }
    }

    private fun footerChild(position: Int, text: String) = onData(anything())
        .inRoot(isDialog())
        .inAdapterView(isAssignableFrom(ListView::class.java))
        .atPosition(position)
        .onChildView(withText(text))

    @After
    fun preservePreviews() {
        val files = File(context.getExternalFilesDir(null), "player-layout-previews")
            .listFiles().orEmpty().filter { it.name.startsWith(PREVIEW_PREFIX) }
        if (files.isEmpty()) return
        val destination = "/sdcard/Download/wizestream-player-layout-previews"
        val commands = listOf("mkdir -p $destination") + files.map { "cp ${it.absolutePath} $destination/" }
        val automation = instrumentation.uiAutomation
        commands.forEach { command ->
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
        }
    }

    private fun createFeed(case: Case, selection: String = ""): Fixture {
        val configuration = Configuration(context.resources.configuration).apply {
            val locale = Locale.forLanguageTag(case.language)
            setLocale(locale)
            setLayoutDirection(locale)
            fontScale = case.fontScale
            screenWidthDp = case.widthDp
            screenHeightDp = case.heightDp
            smallestScreenWidthDp = minOf(case.widthDp, case.heightDp)
            orientation = if (case.widthDp > case.heightDp) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
        }
        val configuredContext = context.createConfigurationContext(configuration)
        val palette = object : ContextThemeWrapper(configuredContext, R.style.LightTheme) {
            override fun getApplicationInfo(): ApplicationInfo = ApplicationInfo(super.getApplicationInfo()).apply {
                flags = flags or ApplicationInfo.FLAG_SUPPORTS_RTL
            }
        }
        val binding = FragmentFeedBinding.inflate(LayoutInflater.from(palette), FrameLayout(palette), false)
        binding.root.layoutDirection = configuration.layoutDirection
        binding.feedControlsRow.layoutDirection = configuration.layoutDirection
        binding.listControls.streamFilterChips.root.layoutDirection = configuration.layoutDirection
        binding.refreshRootView.visibility = View.VISIBLE
        binding.refreshText.text = "Feed last updated: moments ago"
        binding.refreshSubtitleText.visibility = View.GONE
        binding.itemsList.visibility = View.VISIBLE
        StreamFilterControls.bind(binding.listControls.streamFilterChips, selection, true) { }
        binding.listControls.streamFilterChips.filterAll.setText(R.string.filter_all_visible)
        binding.listControls.streamFilterChips.filterWatchAll.setText(R.string.filter_all_visible)
        val preferences = palette.getSharedPreferences("feed_filter_controls_layout_test", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        val state = FeedQuickFilterState(preferences, "layout-profile", FeedGroupEntity.GROUP_ALL_ID)
        FeedQuickFilterControls.bind(binding, state) { }
        return Fixture(binding, state, dp(palette, case.widthDp), dp(palette, case.heightDp))
    }

    private fun assertFilterRowsFit(fixture: Fixture) {
        val binding = fixture.binding
        assertFilterHeaderFits(fixture)
        val filters = binding.listControls.streamFilterChips
        val rows = listOf(filters.streamFilterScroll, filters.streamFilterDownloadedControls)
        assertEquals("Both filter groups must remain available", 2, filters.root.childCount)
        rows.forEach { row ->
            assertEquals(View.VISIBLE, row.visibility)
            assertTrue("Each filter row must have a visible height", row.height > 0)
            assertContained(binding.feedControlsRow, row)
            assertContained(binding.feedHeader, row)
        }
        val rectangles = rows.map { bounds(binding.feedControlsRow, it) }
        val (contentBounds, watchBounds) = rectangles
        val scale = filters.root.resources.configuration.fontScale.coerceAtLeast(1f)
        if (filters.root.width >= (dp(filters.root.context, 352) * scale).roundToInt()) {
            assertEquals(contentBounds.top, watchBounds.top)
            assertTrue(
                "Adjacent filter groups must not overlap",
                if (filters.root.layoutDirection == View.LAYOUT_DIRECTION_RTL) watchBounds.right < contentBounds.left else contentBounds.right < watchBounds.left
            )
        } else {
            assertTrue("Narrow or large-text groups need separate rows", contentBounds.bottom <= watchBounds.top)
        }
        assertEquals("Downloaded must be a sibling of the watch group", filters.watchFilterChipGroup.parent, filters.filterDownloaded.parent)
        val watch = bounds(filters.watchFilterScroll, filters.watchFilterChipGroup)
        val downloaded = bounds(filters.watchFilterScroll, filters.filterDownloaded)
        assertTrue("Watch status and Downloaded must share a row", watch.top < downloaded.bottom && downloaded.top < watch.bottom)
        assertTrue(
            "Downloaded must follow the watch choices in the layout direction",
            if (filters.root.layoutDirection == View.LAYOUT_DIRECTION_RTL) downloaded.right <= watch.left else watch.right <= downloaded.left
        )
        listOf(filters.streamFilterScroll, filters.watchFilterScroll).forEach { scroll ->
            assertFalse("Filter rows must not fade their outer chips", scroll.isHorizontalFadingEdgeEnabled)
        }
        val chips = filters.streamFilterChipGroup.children + filters.watchFilterChipGroup.children + sequenceOf(filters.filterDownloaded)
        val minimum = dp(binding.root.context, 48)
        chips.filter { it.visibility == View.VISIBLE }.forEach { chip ->
            assertTrue("Every chip must retain a 48dp touch target", chip.width >= minimum && chip.height >= minimum)
            assertTextFits(chip as TextView)
        }
        assertContained(binding.feedHeader, binding.feedControlsRow)
        assertContained(binding.root, binding.feedHeader)
        assertTrue("Feed content must start below the complete header", binding.swipeRefreshLayout.top >= binding.feedHeader.bottom)
    }

    private fun assertFilterHeaderFits(fixture: Fixture) {
        val binding = fixture.binding
        val header = binding.listControls.historyQuickFiltersEnabled.parent as ViewGroup
        val minimum = dp(binding.root.context, 48)
        listOf(binding.listControls.historyQuickFiltersEnabled, binding.listControls.historyQuickFiltersExpand).forEach {
            assertTrue("Filter actions must retain 48dp touch targets", it.width >= minimum && it.height >= minimum)
            assertContained(header, it)
        }
        assertTextFits(binding.listControls.historyQuickFiltersEnabled)
        val toggle = bounds(header, binding.listControls.historyQuickFiltersEnabled)
        val expand = bounds(header, binding.listControls.historyQuickFiltersExpand)
        assertTrue("Filter actions must not overlap", !Rect.intersects(toggle, expand))
        assertTrue("Filter actions must stay away from screen edges", minOf(toggle.left, expand.left) > 0 && maxOf(toggle.right, expand.right) < header.width)
        assertContained(binding.feedHeader, binding.listControls.root)
    }

    private fun assertChipRevealed(scroll: HorizontalScrollView, chip: View) {
        val rectangle = bounds(scroll, chip)
        val viewport = Rect(scroll.scrollX + scroll.paddingLeft, 0, scroll.scrollX + scroll.width - scroll.paddingRight, scroll.height)
        if (rectangle.width() <= viewport.width()) {
            assertTrue("The restored chip must be visible: $rectangle in $viewport", viewport.contains(rectangle))
        } else {
            assertEquals(
                "An oversized chip must reveal the start of its label",
                if (scroll.layoutDirection == View.LAYOUT_DIRECTION_RTL) viewport.right else viewport.left,
                if (scroll.layoutDirection == View.LAYOUT_DIRECTION_RTL) rectangle.right else rectangle.left
            )
        }
    }

    private fun assertTextFits(view: TextView) {
        assertTrue("${view.resources.getResourceEntryName(view.id)} must have a laid-out label", view.lineCount > 0)
        val textHeight = view.layout.getLineBottom(view.lineCount - 1)
        assertTrue("${view.resources.getResourceEntryName(view.id)} must not clip its label vertically", textHeight <= view.height - view.compoundPaddingTop - view.compoundPaddingBottom)
    }

    private fun measure(fixture: Fixture) {
        fixture.binding.root.requestLayout()
        fixture.binding.root.measure(exactly(fixture.width), exactly(fixture.height))
        fixture.binding.root.layout(0, 0, fixture.width, fixture.height)
    }

    private fun assertContained(container: ViewGroup, child: View) {
        val rectangle = bounds(container, child)
        assertTrue("Filter controls must fit inside their measured ancestor: $rectangle in ${container.width}x${container.height}", Rect(0, 0, container.width, container.height).contains(rectangle))
    }

    private fun bounds(container: ViewGroup, child: View): Rect = Rect().also {
        child.getDrawingRect(it)
        container.offsetDescendantRectToMyCoords(child, it)
    }

    private fun savePreview(fixture: Fixture, name: String) {
        val height = minOf(fixture.height, fixture.binding.feedHeader.bottom + dp(fixture.binding.root.context, 16))
        val bitmap = Bitmap.createBitmap(fixture.width, height, Bitmap.Config.ARGB_8888)
        try {
            fixture.binding.root.draw(Canvas(bitmap))
            val folder = File(context.getExternalFilesDir(null), "player-layout-previews").apply { mkdirs() }
            File(folder, "$PREVIEW_PREFIX$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
    }

    private fun cases() = listOf(
        Case("narrow", 280),
        Case("phone", 360),
        Case("phone-large", 360, fontScale = 2f),
        Case("wide", 960, heightDp = 640, fontScale = 1.3f),
        Case("rtl-phone", 360, language = "ar"),
        Case("rtl-large", 360, fontScale = 1.5f, language = "ar")
    )

    private fun exactly(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)

    private fun dp(palette: Context, value: Int) = (value * palette.resources.displayMetrics.density).roundToInt()

    private data class Case(val name: String, val widthDp: Int, val heightDp: Int = 800, val fontScale: Float = 1f, val language: String = "en")

    private data class Fixture(val binding: FragmentFeedBinding, val state: FeedQuickFilterState, val width: Int, val height: Int)

    companion object {
        private const val PREVIEW_PREFIX = "feed-filter-controls-"
    }
}
