/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.playlist

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.appcompat.widget.ActionBarContextView
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.NoMatchingViewException
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.longClick
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isDisplayingAtLeast
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.chip.Chip
import io.reactivex.rxjava3.disposables.CompositeDisposable
import java.io.File
import org.hamcrest.Description
import org.hamcrest.Matchers.allOf
import org.hamcrest.TypeSafeMatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.download.DownloadedAvailabilityIndex
import org.schabi.newpipe.download.OfflineDownloadFixture
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.learning.LearningContentManager
import org.schabi.newpipe.learning.LearningMode
import org.schabi.newpipe.local.LocalItemListAdapter
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.settings.SettingsActivity
import org.schabi.newpipe.testUtil.TestDatabase

class PlaylistSelectionUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val learningField = LearningContentManager::class.java.getDeclaredField("instance").apply { isAccessible = true }
    private var oldLearning: Any? = null
    private lateinit var database: AppDatabase
    private lateinit var learning: LearningContentManager
    private lateinit var profile: String
    private lateinit var savedPreferences: Map<String, Any?>
    private lateinit var originalIds: List<Long>
    private lateinit var oldSort: LocalPlaylistSortMode
    private var playlistId = 0L

    @Before
    fun setup() {
        oldLearning = learningField.get(null)
        database = TestDatabase.createReplacingNewPipeDatabase()
        learningField.set(null, null)
        learning = LearningContentManager.getInstance(context)
        profile = ProfileManager.getActiveProfileId(context)
        val duplicate = remote("duplicate", "Match duplicate")
        val local = remote("local", "Local clip").apply {
            sourceType = StreamEntity.SOURCE_TYPE_LOCAL
            url = "content://media/external/video/media/42"
            mimeType = "video/mp4"
            localMediaId = 42
        }
        LocalPlaylistManager(database, profile).createPlaylist(
            "Selection fixture",
            listOf(duplicate, remote("hidden", "Hidden entry"), duplicate, remote("other", "Match different"), local)
        ).blockingGet()
        playlistId = database.playlistDAO().getAllDirectForProfile(profile).single().uid
        originalIds = persistedIds()
        oldSort = LocalPlaylistSortPreferences.get(context, profile, playlistId)
        val keys = listOf(
            context.getString(R.string.learning_mode_key),
            LearningMode.profilePreferenceKey(profile),
            "list_separators_${profile}_playlist:$playlistId",
            "list_separators_${profile}_playlist:${playlistId}_positions"
        )
        savedPreferences = keys.associateWith { preferences.all[it] }
        preferences.edit().putBoolean(keys[0], false).putBoolean(keys[1], false).remove(keys[2]).remove(keys[3]).commit()
    }

    @After
    fun cleanup() {
        try {
            (LearningContentManager::class.java.getDeclaredField("disposables").apply { isAccessible = true }.get(learning) as CompositeDisposable).dispose()
            learningField.set(null, oldLearning)
        } finally {
            if (::database.isInitialized) TestDatabase.closeReplacingNewPipeDatabase(database)
        }
        LocalPlaylistSortPreferences.set(context, profile, playlistId, oldSort)
        preferences.edit().apply {
            savedPreferences.forEach { (key, value) ->
                when (value) {
                    is Boolean -> putBoolean(key, value)
                    is String -> putString(key, value)
                    else -> remove(key)
                }
            }
        }.commit()
    }

    @Test
    fun enteringReverseEditingPreservesOrderWithoutChangingSavedEntries() {
        withPlaylist(LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER) { scenario, fragment ->
            assertDisplayedIds(scenario, fragment, originalIds.reversed())
            headerAction(scenario, fragment, R.id.playlist_edit_toggle).perform(click())
            scenario.onActivity { assertTrue(fragment.editMode) }
            assertDisplayedIds(scenario, fragment, originalIds.reversed())
            headerAction(scenario, fragment, R.id.playlist_edit_toggle).perform(click())
            assertDisplayedIds(scenario, fragment, originalIds.reversed())
            assertEquals(originalIds, persistedIds())
            assertEquals(LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER, LocalPlaylistSortPreferences.get(context, profile, playlistId))
        }
    }

    @Test
    fun doneMenuFinishesEditingWithoutNeedingTheTitleRow() {
        withPlaylist { scenario, fragment ->
            headerAction(scenario, fragment, R.id.playlist_edit_toggle).perform(click())
            scenario.onActivity { activity ->
                assertTrue(fragment.editMode)
                val recycler = fragment.requireView().findViewById<RecyclerView>(R.id.items_list)
                (recycler.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(adapter(fragment).getAdapterPositionForItemIndex(2), 0)
                val menu = androidx.appcompat.widget.PopupMenu(activity, recycler).menu
                activity.menuInflater.inflate(R.menu.menu_local_playlist, menu)
                fragment.onPrepareOptionsMenu(menu)
                val done = menu.findItem(R.id.menu_item_finish_playlist_edit)
                assertTrue(done.isVisible)
                assertTrue(fragment.onOptionsItemSelected(done))
                assertFalse(fragment.editMode)
                fragment.onPrepareOptionsMenu(menu)
                assertFalse(done.isVisible)
            }
            assertEquals(originalIds, persistedIds())
        }
    }

    @Test
    fun reverseDragPersistsAndRetainsItsDisplayAcrossRecreationWhileEditing() {
        withPlaylist(LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER) { scenario, fragment ->
            headerAction(scenario, fragment, R.id.playlist_edit_toggle).perform(click())
            moveFirstTwoRows(scenario, fragment)
            val expected = originalIds.toMutableList().apply { add(lastIndex - 1, removeAt(lastIndex)) }
            waitFor { persistedIds() == expected }
            assertDisplayedIds(scenario, fragment, expected.reversed())
            scenario.recreate()
            lateinit var restored: LocalPlaylistFragment
            scenario.onActivity { restored = it.supportFragmentManager.findFragmentById(R.id.settings_fragment_holder) as LocalPlaylistFragment }
            assertDisplayedIds(scenario, restored, expected.reversed())
            scenario.onActivity { assertTrue(restored.editMode) }
            assertEquals(LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER, LocalPlaylistSortPreferences.get(context, profile, playlistId))
        }
    }

    @Test
    fun metadataSortedEditingChangesToSavedOrderOnlyAfterAnActualMove() {
        withPlaylist(LocalPlaylistSortMode.LONGEST_FIRST) { scenario, fragment ->
            headerAction(scenario, fragment, R.id.playlist_edit_toggle).perform(click())
            assertDisplayedIds(scenario, fragment, originalIds)
            assertEquals(LocalPlaylistSortMode.LONGEST_FIRST, LocalPlaylistSortPreferences.get(context, profile, playlistId))
            moveFirstTwoRows(scenario, fragment)
            val expected = originalIds.toMutableList().apply { add(1, removeAt(0)) }
            waitFor { persistedIds() == expected }
            assertEquals(LocalPlaylistSortMode.PLAYLIST_ORDER, LocalPlaylistSortPreferences.get(context, profile, playlistId))
            assertDisplayedIds(scenario, fragment, expected)
        }
    }

    @Test
    fun filteredReverseEditingCannotMoveOrDiscardHiddenEntries() {
        withPlaylist(LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER) { scenario, fragment ->
            scenario.onActivity { fragment.setContextualSearchQuery("Match") }
            waitFor { rowCount(scenario, fragment) == 3 }
            headerAction(scenario, fragment, R.id.playlist_edit_toggle).perform(click())
            moveFirstTwoRows(scenario, fragment, accepted = false)
            assertEquals(originalIds, persistedIds())
            scenario.onActivity { fragment.setContextualSearchQuery("") }
            assertDisplayedIds(scenario, fragment, originalIds.reversed())
        }
    }

    @Test
    fun selectItemsIsAvailableOutsideEditAndRemovesOnlyTheConfirmedDuplicateOccurrence() {
        withPlaylist { scenario, fragment ->
            scenario.onActivity { assertFalse(fragment.editMode) }
            headerAction(scenario, fragment, R.id.collection_select_move).check(matches(withContentDescription(R.string.playlist_select_items))).check(matches(isDisplayed())).perform(click())
            waitFor { selecting(scenario, fragment) }
            tapRow(scenario, fragment, 2)
            assertSelectionCount(1)
            savePreview("playlist-selection-duplicate")
            chooseAction(R.id.playlist_selection_remove, R.string.playlist_remove_selected)
            onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(click())
            assertEquals("Cancel must leave every occurrence intact", originalIds, persistedIds())
            assertTrue(selecting(scenario, fragment))
            chooseAction(R.id.playlist_selection_remove, R.string.playlist_remove_selected)
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click())
            val expected = listOf(originalIds[0], originalIds[1], originalIds[3], originalIds[4])
            waitFor { persistedIds() == expected && !selecting(scenario, fragment) }
            assertEquals(1, persistedIds().count { it == originalIds[0] })
            scenario.onActivity { assertEquals(expected, adapter(fragment).itemsList.map { (it as org.schabi.newpipe.database.playlist.PlaylistStreamEntry).streamId }) }
        }
    }

    @Test
    fun filteredSortedSelectionMovesAndRemovesOnlyShownRowsWithoutLosingHiddenEntries() {
        withPlaylist(LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER) { scenario, fragment ->
            scenario.onActivity { fragment.setContextualSearchQuery("Match") }
            waitFor { rowCount(scenario, fragment) == 3 }
            headerAction(scenario, fragment, R.id.collection_select_move).perform(click())
            waitFor { selecting(scenario, fragment) }
            chooseAction(R.id.selection_all, R.string.collection_select_all)
            assertSelectionCount(3)
            savePreview("playlist-selection-filtered")
            chooseAction(R.id.playlist_selection_move, R.string.playlist_reorder_selected)
            onView(withText(R.string.collection_move_end)).inRoot(isDialog()).perform(click())
            val moved = listOf(originalIds[1], originalIds[4], originalIds[0], originalIds[2], originalIds[3])
            waitFor { persistedIds() == moved && !selecting(scenario, fragment) }
            assertEquals(3, rowCount(scenario, fragment))
            headerAction(scenario, fragment, R.id.collection_select_move).perform(click())
            waitFor { selecting(scenario, fragment) }
            chooseAction(R.id.selection_all, R.string.collection_select_all)
            chooseAction(R.id.playlist_selection_remove, R.string.playlist_remove_selected)
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click())
            val remaining = listOf(originalIds[1], originalIds[4])
            waitFor { persistedIds() == remaining && !selecting(scenario, fragment) }
            scenario.onActivity { fragment.setContextualSearchQuery("") }
            waitFor { rowCount(scenario, fragment) == 2 }
            assertEquals("A temporary sort must not become the saved order", remaining, persistedIds())
        }
    }

    @Test
    fun movingFilteredRowsToAnotherPlaylistKeepsHiddenRowsAndCancellingDoesNotWrite() {
        LocalPlaylistManager(database, profile).createPlaylist("Move destination", listOf(remote("target", "Existing destination entry"))).blockingGet()
        val destinationId = database.playlistDAO().getAllDirectForProfile(profile).single { it.name == "Move destination" }.uid
        fun destinationIds() = database.playlistStreamDAO().getQuickAddEntries(destinationId).map { it.streamUid }
        val before = destinationIds()
        withPlaylist(LocalPlaylistSortMode.REVERSE_PLAYLIST_ORDER) { scenario, fragment ->
            scenario.onActivity { fragment.setContextualSearchQuery("Match") }
            waitFor { rowCount(scenario, fragment) == 3 }
            headerAction(scenario, fragment, R.id.collection_select_move).perform(click())
            waitFor { selecting(scenario, fragment) }
            tapRow(scenario, fragment, 0)
            tapRow(scenario, fragment, 1)
            chooseAction(R.id.playlist_selection_transfer, R.string.playlist_move_to_playlist)
            onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(click())
            assertEquals(originalIds, persistedIds())
            assertEquals(before, destinationIds())
            assertTrue(selecting(scenario, fragment))

            chooseAction(R.id.playlist_selection_transfer, R.string.playlist_move_to_playlist)
            onView(withText("Move destination")).inRoot(isDialog()).perform(click())
            val remaining = listOf(originalIds[0], originalIds[1], originalIds[4])
            val transferred = before + listOf(originalIds[3], originalIds[2])
            waitFor { persistedIds() == remaining && destinationIds() == transferred && !selecting(scenario, fragment) }
            assertEquals("Only the selected duplicate occurrence should move", 1, persistedIds().count { it == originalIds[0] })
            scenario.onActivity { fragment.setContextualSearchQuery("") }
            waitFor { rowCount(scenario, fragment) == remaining.size }
            assertEquals("Hidden rows must retain their saved order", remaining, persistedIds())
        }
    }

    @Test
    fun changingSearchEndsSelectionAndLocalMediaKeepsQueueAndPlaylistActions() {
        withPlaylist { scenario, fragment ->
            headerAction(scenario, fragment, R.id.collection_select_move).perform(click())
            waitFor { selecting(scenario, fragment) }
            tapRow(scenario, fragment, 0)
            scenario.onActivity { fragment.setContextualSearchQuery("Local clip") }
            waitFor { rowCount(scenario, fragment) == 1 && !selecting(scenario, fragment) }
            assertEquals(originalIds, persistedIds())
            val select = headerAction(scenario, fragment, R.id.collection_select_move)
            lateinit var normalControls: View
            scenario.onActivity {
                normalControls = fragment.requireView().findViewById(R.id.local_playlist_edit_controls)
            }
            select.perform(click())
            waitFor { selecting(scenario, fragment) }
            tapRow(scenario, fragment, 0)
            openSelectionOverflow()
            assertMenuEnabled(R.string.enqueue_stream, true)
            assertMenuEnabled(R.string.playlist_copy_to_playlist, true)
            assertMenuEnabled(R.string.playlist_download_selected, false)
            savePreview("playlist-selection-local-media")
            scenario.onActivity {
                assertEquals(View.GONE, normalControls.visibility)
            }
            // Back dismisses the overflow popup; it need not also finish contextual selection.
            pressBack()
            if (selecting(scenario, fragment)) {
                onView(withId(androidx.appcompat.R.id.action_mode_close_button)).perform(click())
            }
            waitFor { !selecting(scenario, fragment) }
            scenario.onActivity { assertEquals(View.VISIBLE, normalControls.visibility) }
            headerAction(scenario, fragment, R.id.playlist_edit_toggle).perform(click())
            headerAction(scenario, fragment, R.id.playlist_edit_toggle).perform(click())
            scenario.onActivity { fragment.setContextualSearchQuery("") }
            waitFor { rowCount(scenario, fragment) == originalIds.size }
            assertEquals("Leaving Edit while filtered must retain hidden playlist entries", originalIds, persistedIds())
        }
    }

    @Test
    fun streamFilterChipsCombineWithSearchAndRestoreAfterRecreation() {
        prepareFilterEntries()
        withPlaylist { scenario, fragment ->
            clickChip(scenario, fragment, R.id.filter_live)
            assertDisplayedIds(scenario, fragment, listOf(originalIds[1]))
            scenario.onActivity {
                assertEquals(listOf("https://example.test/video/hidden"), fragment.playQueue.streams.map { it.url })
                val completeQueue = LocalPlaylistFragment::class.java.getDeclaredMethod("getCompletePlaylistPlayQueue").apply { isAccessible = true }.invoke(fragment) as PlayQueue
                assertEquals("Whole-playlist shuffle must still include hidden entries", originalIds.size, completeQueue.streams.size)
            }

            clickChip(scenario, fragment, R.id.filter_videos)
            assertDisplayedIds(scenario, fragment, originalIds)
            clickChip(scenario, fragment, R.id.filter_live)
            clickChip(scenario, fragment, R.id.filter_unwatched)
            assertDisplayedIds(scenario, fragment, listOf(originalIds[0], originalIds[2]))
            scenario.onActivity { fragment.setContextualSearchQuery("different") }
            assertDisplayedIds(scenario, fragment, emptyList())
            scenario.onActivity { fragment.setContextualSearchQuery("") }
            assertDisplayedIds(scenario, fragment, listOf(originalIds[0], originalIds[2]))
            clickChip(scenario, fragment, R.id.filter_watch_all)
            clickChip(scenario, fragment, R.id.filter_partially_watched)
            assertDisplayedIds(scenario, fragment, listOf(originalIds[3]))

            scenario.recreate()
            lateinit var restored: LocalPlaylistFragment
            scenario.onActivity { activity ->
                restored = activity.supportFragmentManager.findFragmentById(R.id.settings_fragment_holder) as LocalPlaylistFragment
                activity.findViewById<AppBarLayout>(R.id.settings_app_bar).setExpanded(false, false)
                assertTrue(restored.requireView().findViewById<Chip>(R.id.filter_videos).isChecked)
                assertTrue(restored.requireView().findViewById<Chip>(R.id.filter_partially_watched).isChecked)
            }
            assertDisplayedIds(scenario, restored, listOf(originalIds[3]))
            clickChip(scenario, restored, R.id.filter_watched)
            assertDisplayedIds(scenario, restored, listOf(originalIds[3], originalIds[4]))
            clickChip(scenario, restored, R.id.filter_watch_all)
            clickChip(scenario, restored, R.id.filter_all)
            assertDisplayedIds(scenario, restored, originalIds)
            assertEquals("Filtering must never rewrite the playlist", originalIds, persistedIds())
        }
    }

    @Test
    fun chipFilteredBatchEditsPreserveHiddenEntriesAndDuplicateOccurrences() {
        prepareFilterEntries()
        withPlaylist { scenario, fragment ->
            clickChip(scenario, fragment, R.id.filter_videos)
            clickChip(scenario, fragment, R.id.filter_unwatched)
            assertDisplayedIds(scenario, fragment, listOf(originalIds[0], originalIds[2]))
            headerAction(scenario, fragment, R.id.playlist_edit_toggle).perform(click())
            headerAction(scenario, fragment, R.id.playlist_edit_toggle).perform(click())
            assertDisplayedIds(scenario, fragment, listOf(originalIds[0], originalIds[2]))
            headerAction(scenario, fragment, R.id.collection_select_move).perform(click())
            waitFor { selecting(scenario, fragment) }
            tapRow(scenario, fragment, 0)
            clickChip(scenario, fragment, R.id.filter_partially_watched)
            waitFor { !selecting(scenario, fragment) }
            assertEquals(originalIds, persistedIds())
            clickChip(scenario, fragment, R.id.filter_partially_watched)
            headerAction(scenario, fragment, R.id.collection_select_move).perform(click())
            waitFor { selecting(scenario, fragment) }
            chooseAction(R.id.selection_all, R.string.collection_select_all)
            chooseAction(R.id.playlist_selection_move, R.string.playlist_reorder_selected)
            onView(withText(R.string.collection_move_end)).inRoot(isDialog()).perform(click())
            val moved = listOf(originalIds[1], originalIds[3], originalIds[4], originalIds[0], originalIds[2])
            waitFor { persistedIds() == moved && !selecting(scenario, fragment) }
            assertDisplayedIds(scenario, fragment, listOf(originalIds[0], originalIds[2]))
            headerAction(scenario, fragment, R.id.collection_select_move).perform(click())
            waitFor { selecting(scenario, fragment) }
            tapRow(scenario, fragment, 1)
            chooseAction(R.id.playlist_selection_remove, R.string.playlist_remove_selected)
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click())
            val remaining = moved.dropLast(1)
            waitFor { persistedIds() == remaining && !selecting(scenario, fragment) }
            clickChip(scenario, fragment, R.id.filter_watch_all)
            clickChip(scenario, fragment, R.id.filter_all)
            assertDisplayedIds(scenario, fragment, remaining)
            assertEquals(1, persistedIds().count { it == originalIds[0] })
        }
    }

    @Test
    fun deletingAChipFilteredLocalVideoKeepsHiddenRowsInTheSavedPlaylist() {
        prepareFilterEntries()
        withPlaylist { scenario, fragment ->
            clickChip(scenario, fragment, R.id.filter_watched)
            assertDisplayedIds(scenario, fragment, listOf(originalIds[4]))
            tapRow(scenario, fragment, 0, longPress = true)
            onView(withText(R.string.delete)).inRoot(isDialog()).perform(click())
            val remaining = originalIds.dropLast(1)
            waitFor { persistedIds() == remaining }
            assertDisplayedIds(scenario, fragment, emptyList())
            clickChip(scenario, fragment, R.id.filter_watch_all)
            assertDisplayedIds(scenario, fragment, remaining)
        }
    }

    @Test
    fun downloadedFilterTracksLocalFileAvailabilityAfterRecreation() {
        val download = OfflineDownloadFixture(context)
        try {
            val duplicate = checkNotNull(database.streamDAO().getStreamDirect(originalIds[0]))
            database.streamDAO().update(duplicate.copy(url = download.source))
            download.register()
            DownloadedAvailabilityIndex.invalidate(context)
            waitFor { DownloadedAvailabilityIndex.isAvailable(duplicate.serviceId, download.source) }

            withPlaylist { scenario, fragment ->
                clickChip(scenario, fragment, R.id.filter_downloaded)
                assertDisplayedIds(scenario, fragment, listOf(originalIds[0], originalIds[2]))
                scenario.recreate()
                lateinit var restored: LocalPlaylistFragment
                scenario.onActivity { activity ->
                    restored = activity.supportFragmentManager.findFragmentById(R.id.settings_fragment_holder) as LocalPlaylistFragment
                    activity.findViewById<AppBarLayout>(R.id.settings_app_bar).setExpanded(false, false)
                    assertTrue(restored.requireView().findViewById<Chip>(R.id.filter_downloaded).isChecked)
                }
                assertDisplayedIds(scenario, restored, listOf(originalIds[0], originalIds[2]))

                assertTrue(download.video.delete())
                DownloadedAvailabilityIndex.invalidate(context)
                waitFor { !DownloadedAvailabilityIndex.isAvailable(duplicate.serviceId, download.source) }
                assertDisplayedIds(scenario, restored, emptyList())
                clickChip(scenario, restored, R.id.filter_downloaded)
                assertDisplayedIds(scenario, restored, originalIds)
                assertEquals("Losing a local copy must not remove saved playlist occurrences", originalIds, persistedIds())
            }
        } finally {
            download.close()
            DownloadedAvailabilityIndex.invalidate(context)
        }
    }

    private fun prepareFilterEntries() {
        val live = checkNotNull(database.streamDAO().getStreamDirect(originalIds[1]))
        database.streamDAO().update(live.copy(streamType = StreamType.LIVE_STREAM, duration = -1))
        database.streamStateDAO().upsert(StreamStateEntity(originalIds[3], 20_000, profile))
        database.streamStateDAO().upsert(StreamStateEntity(originalIds[4], 60_000, profile))
        // Watch status from another profile must not affect this playlist's chips.
        database.streamStateDAO().upsert(StreamStateEntity(originalIds[0], 60_000, "other-profile"))
    }

    private fun clickChip(scenario: ActivityScenario<SettingsActivity>, fragment: LocalPlaylistFragment, id: Int) {
        scenario.onActivity { fragment.requireView().findViewById<Chip>(id).performClick() }
    }

    private fun assertDisplayedIds(scenario: ActivityScenario<SettingsActivity>, fragment: LocalPlaylistFragment, expected: List<Long>) {
        waitFor {
            var displayed = emptyList<Long>()
            scenario.onActivity { displayed = adapter(fragment).itemsList.map { (it as PlaylistStreamEntry).streamId } }
            displayed == expected
        }
    }

    private fun withPlaylist(mode: LocalPlaylistSortMode = LocalPlaylistSortMode.PLAYLIST_ORDER, block: (ActivityScenario<SettingsActivity>, LocalPlaylistFragment) -> Unit) {
        LocalPlaylistSortPreferences.set(context, profile, playlistId, mode)
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            lateinit var fragment: LocalPlaylistFragment
            scenario.onActivity { activity ->
                fragment = LocalPlaylistFragment.getInstance(playlistId, "Selection fixture")
                activity.supportFragmentManager.beginTransaction().replace(R.id.settings_fragment_holder, fragment).commitNow()
                // Keep the settings-only expanded header from clipping the playlist fixture.
                activity.findViewById<AppBarLayout>(R.id.settings_app_bar).setExpanded(false, false)
            }
            waitFor { rowCount(scenario, fragment) == originalIds.size }
            block(scenario, fragment)
        }
    }

    private fun headerAction(scenario: ActivityScenario<SettingsActivity>, fragment: LocalPlaylistFragment, id: Int): androidx.test.espresso.ViewInteraction {
        scenario.onActivity {
            val recycler = fragment.requireView().findViewById<RecyclerView>(R.id.items_list)
            (recycler.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(0, 0)
        }
        waitFor {
            var visible = false
            scenario.onActivity {
                val action = fragment.requireView().findViewById<View>(id)
                visible = action != null && !action.isLayoutRequested && isDisplayingAtLeast(90).matches(action)
            }
            visible
        }
        return onView(withId(id))
    }

    private fun tapRow(scenario: ActivityScenario<SettingsActivity>, fragment: LocalPlaylistFragment, itemIndex: Int, longPress: Boolean = false) {
        var position = RecyclerView.NO_POSITION
        scenario.onActivity {
            val recycler = fragment.requireView().findViewById<RecyclerView>(R.id.items_list)
            position = adapter(fragment).getAdapterPositionForItemIndex(itemIndex)
            (recycler.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(position, 0)
        }
        var geometry = ""
        try {
            waitFor {
                var visible = false
                scenario.onActivity {
                    val recycler = fragment.requireView().findViewById<RecyclerView>(R.id.items_list)
                    val row = recycler.findViewHolderForAdapterPosition(position)?.itemView
                    visible = row != null && !row.isLayoutRequested && isDisplayingAtLeast(90).matches(row)
                    if (!visible) {
                        val manager = recycler.layoutManager as LinearLayoutManager
                        geometry = "position=$position count=${recycler.adapter?.itemCount} " +
                            "first=${manager.findFirstVisibleItemPosition()} last=${manager.findLastVisibleItemPosition()} " +
                            "pending=${recycler.hasPendingAdapterUpdates()} " +
                            "row=${row?.let(::describeBounds)} " +
                            "list=${describeBounds(recycler)} " +
                            "ancestors=${generateSequence(recycler.parent as? View) { it.parent as? View }.take(8).joinToString { describeBounds(it) }}"
                    }
                }
                visible
            }
        } catch (error: AssertionError) {
            throw AssertionError("Playlist row did not become visible: $geometry", error)
        }
        onView(object : TypeSafeMatcher<View>() {
            override fun describeTo(description: Description) {
                description.appendText("playlist row at adapter position $position")
            }
            override fun matchesSafely(view: View): Boolean {
                val parent = view.parent as? RecyclerView ?: return false
                return parent.id == R.id.items_list && parent.getChildAdapterPosition(view) == position
            }
        }).perform(if (longPress) longClick() else click())
    }

    private fun describeBounds(view: View): String {
        val rect = android.graphics.Rect()
        val visible = view.getGlobalVisibleRect(rect)
        return "${view.javaClass.simpleName}(${view.left},${view.top},${view.right},${view.bottom};" +
            " measured=${view.measuredWidth}x${view.measuredHeight};" +
            " visible=$visible:$rect; requested=${view.isLayoutRequested})"
    }

    private fun moveFirstTwoRows(scenario: ActivityScenario<SettingsActivity>, fragment: LocalPlaylistFragment, accepted: Boolean = true) {
        scenario.onActivity {
            val recycler = fragment.requireView().findViewById<RecyclerView>(R.id.items_list)
            (recycler.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(adapter(fragment).getAdapterPositionForItemIndex(0), 0)
        }
        waitFor {
            var ready = false
            scenario.onActivity {
                val recycler = fragment.requireView().findViewById<RecyclerView>(R.id.items_list)
                ready = (0..1).all { recycler.findViewHolderForAdapterPosition(adapter(fragment).getAdapterPositionForItemIndex(it)) != null }
            }
            ready
        }
        scenario.onActivity {
            val recycler = fragment.requireView().findViewById<RecyclerView>(R.id.items_list)
            val source = checkNotNull(recycler.findViewHolderForAdapterPosition(adapter(fragment).getAdapterPositionForItemIndex(0)))
            val target = checkNotNull(recycler.findViewHolderForAdapterPosition(adapter(fragment).getAdapterPositionForItemIndex(1)))
            val callback = LocalPlaylistFragment::class.java.getDeclaredMethod("getItemTouchCallback").apply { isAccessible = true }.invoke(fragment) as ItemTouchHelper.Callback
            assertEquals(accepted, callback.onMove(recycler, source, target))
            callback.clearView(recycler, source)
        }
    }

    private fun chooseAction(id: Int, title: Int) {
        try {
            onView(allOf(withId(id), isDescendantOfA(isAssignableFrom(ActionBarContextView::class.java)), isDisplayed())).perform(click())
        } catch (_: NoMatchingViewException) {
            openSelectionOverflow()
            onView(withText(title)).perform(click())
        }
    }

    private fun assertSelectionCount(count: Int) {
        onView(withText(context.getString(R.string.collection_selected, count)))
            .check(matches(isDisplayed()))
            .check { view, error ->
                if (error != null) throw error
                val layout = (view as TextView).layout
                assertTrue("The selected count must be laid out", layout.lineCount > 0)
                assertEquals("The selected count must remain fully visible", 0, layout.getEllipsisCount(0))
            }
    }

    private fun openSelectionOverflow() {
        onView(
            allOf(
                withContentDescription(androidx.appcompat.R.string.abc_action_menu_overflow_description),
                isDescendantOfA(isAssignableFrom(ActionBarContextView::class.java)),
                isDisplayed()
            )
        ).perform(click())
    }

    private fun assertMenuEnabled(title: Int, expected: Boolean) {
        onView(withText(title)).check { view, error ->
            if (error != null) throw error
            var current: View? = view
            var enabled = true
            while (current != null) {
                enabled = enabled && current.isEnabled
                current = current.parent as? View
            }
            assertEquals("Action eligibility must match the selected media", expected, enabled)
        }
    }

    private fun adapter(fragment: LocalPlaylistFragment) = fragment.requireView().findViewById<RecyclerView>(R.id.items_list).adapter as LocalItemListAdapter

    private fun selecting(scenario: ActivityScenario<SettingsActivity>, fragment: LocalPlaylistFragment): Boolean {
        var selecting = false
        scenario.onActivity { selecting = adapter(fragment).isSelecting }
        return selecting
    }

    private fun rowCount(scenario: ActivityScenario<SettingsActivity>, fragment: LocalPlaylistFragment): Int {
        var count = 0
        scenario.onActivity { count = adapter(fragment).itemsList.size }
        return count
    }

    private fun persistedIds() = database.playlistStreamDAO().getQuickAddEntries(playlistId).map { it.streamUid }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        do {
            if (condition()) return
            SystemClock.sleep(25)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("Playlist UI did not reach its expected state")
    }

    private fun savePreview(name: String) {
        instrumentation.waitForIdleSync()
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        val file = File(context.getExternalFilesDir(null), "$name.png")
        try {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
        val destination = "/sdcard/Download/wizestream-player-layout-previews"
        listOf("mkdir -p $destination", "cp ${file.absolutePath} $destination/").forEach { command ->
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
        }
    }

    private fun remote(id: String, title: String) = StreamEntity(
        serviceId = 0,
        url = "https://example.test/video/$id",
        title = title,
        streamType = StreamType.VIDEO_STREAM,
        duration = 60,
        uploader = "Example channel"
    )
}
