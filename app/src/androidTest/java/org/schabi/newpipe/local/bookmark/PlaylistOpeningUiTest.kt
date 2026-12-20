/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.bookmark

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.fragment.app.FragmentManager
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isChecked
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.learning.model.LearningContentSourceEntity
import org.schabi.newpipe.database.playlist.PlaylistLocalItem
import org.schabi.newpipe.database.playlist.model.PlaylistEntity
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity
import org.schabi.newpipe.database.playlist.model.PlaylistStreamEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.learning.LearningContentManager
import org.schabi.newpipe.learning.LearningMode
import org.schabi.newpipe.local.LibraryServiceScope
import org.schabi.newpipe.local.LocalItemListAdapter
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.profiles.ProfileTransferPreferences
import org.schabi.newpipe.settings.tabs.Tab
import org.schabi.newpipe.settings.tabs.TabsManager
import org.schabi.newpipe.testUtil.TestDatabase
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ServiceHelper

@RunWith(AndroidJUnit4::class)
class PlaylistOpeningUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val queryExecutor = Executors.newSingleThreadExecutor()
    private lateinit var database: AppDatabase
    private lateinit var savedPreferences: Map<String, Any?>
    private lateinit var first: String
    private lateinit var second: String
    private lateinit var firstRows: List<Long>
    private lateinit var secondRows: List<Long>

    @Before
    fun setup() {
        savedPreferences = preferences.all.toMap()
        database = TestDatabase.createReplacingNewPipeDatabase(queryExecutor)
        val suffix = UUID.randomUUID().toString().take(8)
        first = requireNotNull(ProfileManager.createProfile(context, "Opening A $suffix")).id
        second = requireNotNull(ProfileManager.createProfile(context, "Opening B $suffix")).id
        assertTrue(ProfileManager.setActiveProfile(context, first))
        ServiceHelper.setSelectedServiceId(context, ServiceList.YouTube.serviceId)
        firstRows = seedPlaylists(first, "A")
        secondRows = seedPlaylists(second, "B")
        TabsManager.getManager(context).saveTabs(listOf(Tab.Type.BLANK.tab))
        preferences.edit().putBoolean("github_star_prompt_completed", true)
            .putBoolean(context.getString(R.string.learning_mode_key), false).commit()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    @After
    fun tearDown() {
        try {
            if (::first.isInitialized) ProfileManager.deleteProfile(context, first)
            if (::second.isInitialized) ProfileManager.deleteProfile(context, second)
            if (::savedPreferences.isInitialized) restorePreferences()
        } finally {
            try {
                try {
                    queryExecutor.submit {}.get(5, SECONDS)
                } finally {
                    if (::database.isInitialized) TestDatabase.closeReplacingNewPipeDatabase(database)
                }
                queryExecutor.submit {}.get(5, SECONDS)
            } finally {
                queryExecutor.shutdown()
                assertTrue("Playlist queries did not stop", queryExecutor.awaitTermination(5, SECONDS))
            }
        }
    }

    @Test
    fun freshOpeningsUseLastUsedAllOrAFixedCategoryWithoutChangingPlaylistOrder() {
        val originalOrder = persistedOrder(first)
        withBookmarks { scenario ->
            assertState(scenario, first, PlaylistCategories.ALL, R.string.playlist_categories_all, firstRows)
            openOpeningDialog(scenario)
            onView(withText(R.string.playlist_opening_last_used)).inRoot(isDialog()).check(matches(isChecked()))
            chooseDialogText(context.getString(R.string.cancel))
            chooseFilter("Courses")
            assertState(scenario, first, "courses", "Courses", listOf(firstRows[0]))
            reopen(scenario)
            assertState(scenario, first, "courses", "Courses", listOf(firstRows[0]))

            chooseOpening(scenario, "Music", fromManage = true)
            assertState(scenario, first, "courses", "Courses", listOf(firstRows[0]))
            chooseFilter(context.getString(R.string.playlist_uncategorized))
            reopen(scenario)
            assertState(scenario, first, "music", "Music", listOf(firstRows[1]))

            chooseOpening(scenario, context.getString(R.string.playlist_categories_all))
            chooseFilter("Courses")
            reopen(scenario)
            assertState(scenario, first, PlaylistCategories.ALL, R.string.playlist_categories_all, firstRows)
            chooseOpening(scenario, context.getString(R.string.playlist_opening_last_used))
            chooseFilter(context.getString(R.string.playlist_uncategorized))
        }
        // A different activity and fragment cannot inherit the previous fragment's @State fields.
        withBookmarks { scenario ->
            assertState(scenario, first, PlaylistCategories.UNCATEGORIZED, R.string.playlist_uncategorized, listOf(firstRows[2]))
        }
        assertEquals(originalOrder, persistedOrder(first))
    }

    @Test
    fun recreationAndBackStackKeepTheCurrentFilterButFreshOpeningUsesTheFixedChoice() {
        withBookmarks { scenario ->
            assertState(scenario, first, PlaylistCategories.ALL, R.string.playlist_categories_all, firstRows)
            chooseOpening(scenario, context.getString(R.string.playlist_categories_all))
            chooseFilter("Courses")
            scenario.recreate()
            assertState(scenario, first, "courses", "Courses", listOf(firstRows[0]))
            onActivity(scenario) { activity ->
                NavigationHelper.openBookmarksFragment(activity.supportFragmentManager)
                activity.supportFragmentManager.executePendingTransactions()
            }
            assertState(scenario, first, PlaylistCategories.ALL, R.string.playlist_categories_all, firstRows)
            chooseFilter("Music")
            assertState(scenario, first, "music", "Music", listOf(firstRows[1]))
            onActivity(scenario) { it.supportFragmentManager.popBackStackImmediate() }
            // The restored view can show its rows before onResume remembers its category.
            awaitCondition({ "Restored bookmarks did not resume" }) {
                var resumed = false
                onActivity(scenario) { resumed = current(it).isResumed }
                resumed
            }
            assertState(scenario, first, "courses", "Courses", listOf(firstRows[0]))
            assertEquals("courses", PlaylistOpeningPreferences.getLastCategory(context, first))
            reopen(scenario)
            assertState(scenario, first, PlaylistCategories.ALL, R.string.playlist_categories_all, firstRows)
        }
    }

    @Test
    fun queuedCategoryChangeAfterDetachIsIgnored() {
        withBookmarks { scenario ->
            lateinit var previous: BookmarkFragment
            onActivity(scenario) { previous = current(it) }
            reopen(scenario)
            awaitCondition({ "Previous bookmarks did not detach" }) {
                var detached = false
                onActivity(scenario) { detached = previous.context == null }
                detached
            }
            onActivity(scenario) {
                val selection = previous.selectedCategory
                previous.onSharedPreferenceChanged(preferences, PlaylistCategories.preferenceKey(first))
                assertEquals(selection, previous.selectedCategory)
            }
        }
    }

    @Test
    fun aPendingChoiceUsesItsCapturedOwnerAndProfileSwitchRejectsForeignSavedState() {
        PlaylistOpeningPreferences.setOpeningCategory(context, second, PlaylistCategories.UNCATEGORIZED)
        withBookmarks { scenario ->
            assertState(scenario, first, PlaylistCategories.ALL, R.string.playlist_categories_all, firstRows)
            onActivity(scenario) { activity ->
                current(activity).requireView().findViewById<View>(R.id.playlist_category_filter).performClick()
                assertTrue(ProfileManager.setActiveProfile(context, second))
            }
            chooseDialogText("Music")
            assertEquals("music", PlaylistOpeningPreferences.getLastCategory(context, first))
            assertEquals(PlaylistCategories.ALL, PlaylistOpeningPreferences.getLastCategory(context, second))
            scenario.recreate()
            assertState(scenario, second, PlaylistCategories.UNCATEGORIZED, R.string.playlist_uncategorized, listOf(secondRows[2]))
            onActivity(scenario) { assertTrue(ProfileManager.setActiveProfile(context, first)) }
            scenario.recreate()
            assertState(scenario, first, "music", "Music", listOf(firstRows[1]))
        }
    }

    @Test
    fun renamingDeletingAndReplacingCategoriesUpdateTheLiveViewAndLaterOpenings() {
        val originalOrder = persistedOrder(first)
        withBookmarks { scenario ->
            assertState(scenario, first, PlaylistCategories.ALL, R.string.playlist_categories_all, firstRows)
            chooseOpening(scenario, "Courses")
            chooseFilter("Courses")
            onView(withId(R.id.playlist_category_manage)).perform(click())
            chooseDialogText("Courses")
            chooseDialogText(context.getString(R.string.rename))
            onView(withId(R.id.dialogEditText)).inRoot(isDialog()).perform(replaceText("Renamed courses"), closeSoftKeyboard())
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click())
            assertState(scenario, first, "courses", "Renamed courses", listOf(firstRows[0]))
            reopen(scenario)
            assertState(scenario, first, "courses", "Renamed courses", listOf(firstRows[0]))

            onView(withId(R.id.playlist_category_manage)).perform(click())
            chooseDialogText("Renamed courses")
            chooseDialogText(context.getString(R.string.delete))
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click())
            assertState(scenario, first, PlaylistCategories.ALL, R.string.playlist_categories_all, firstRows)
            assertEquals(PlaylistCategories.ALL, PlaylistOpeningPreferences.getOpeningCategory(context, first))
            assertEquals(PlaylistCategories.ALL, PlaylistOpeningPreferences.getLastCategory(context, first))
            assertEquals(originalOrder, persistedOrder(first))

            chooseOpening(scenario, "Music")
            chooseFilter("Music")
            val imported = PlaylistCategories().apply { rename("imported", "Imported") }
            preferences.edit().putString(PlaylistCategories.preferenceKey(second), imported.toJson()).commit()
            PlaylistOpeningPreferences.setOpeningCategory(context, second, "imported")
            ProfileTransferPreferences.copy(context, second, first, true, emptyMap())
            assertState(scenario, first, PlaylistCategories.ALL, R.string.playlist_categories_all, firstRows)
            assertEquals(PlaylistCategories.ALL, PlaylistOpeningPreferences.getOpeningCategory(context, first))
            assertEquals("imported", PlaylistOpeningPreferences.getOpeningCategory(context, second))
            reopen(scenario)
            assertState(scenario, first, PlaylistCategories.ALL, R.string.playlist_categories_all, firstRows)
        }
        assertEquals(originalOrder, persistedOrder(first))
    }

    @Test
    fun learningSurvivesRecreationAndFreshOpeningUntilTheProfileIsExcluded() {
        preferences.edit().putBoolean(context.getString(R.string.learning_mode_key), true)
            .putBoolean(LearningMode.profilePreferenceKey(first), true).commit()
        database.learningContentDAO().upsertSource(
            LearningContentSourceEntity(
                sourceId = LearningContentManager.localPlaylistSourceId(firstRows[0]),
                sourceType = LearningContentSourceEntity.TYPE_LOCAL_PLAYLIST,
                localPlaylistId = firstRows[0],
                title = "A Course"
            )
        )
        withBookmarks { scenario ->
            assertState(scenario, first, PlaylistCategories.ALL, R.string.playlist_categories_all, firstRows)
            chooseOpening(scenario, context.getString(R.string.learning_for_learning))
            chooseFilter(context.getString(R.string.learning_for_learning))
            assertState(scenario, first, PlaylistOpeningPreferences.LEARNING_CATEGORY, R.string.learning_for_learning, listOf(firstRows[0]))
            scenario.recreate()
            assertState(scenario, first, PlaylistOpeningPreferences.LEARNING_CATEGORY, R.string.learning_for_learning, listOf(firstRows[0]))
            reopen(scenario)
            assertState(scenario, first, PlaylistOpeningPreferences.LEARNING_CATEGORY, R.string.learning_for_learning, listOf(firstRows[0]))

            preferences.edit().putBoolean(LearningMode.profilePreferenceKey(first), false).commit()
            assertState(scenario, first, PlaylistCategories.ALL, R.string.playlist_categories_all, firstRows)
            reopen(scenario)
            assertState(scenario, first, PlaylistCategories.ALL, R.string.playlist_categories_all, firstRows)
            openOpeningDialog(scenario)
            onView(withText(R.string.learning_for_learning)).inRoot(isDialog()).check(doesNotExist())
            chooseDialogText(context.getString(R.string.cancel))
        }
    }

    @Test
    fun assigningAPlaylistChangesOnlyItsMembershipAndNeverTheRememberedFilterOrOrder() {
        val originalOrder = persistedOrder(first)
        withBookmarks { scenario ->
            assertState(scenario, first, PlaylistCategories.ALL, R.string.playlist_categories_all, firstRows)
            chooseFilter("Courses")
            assertState(scenario, first, "courses", "Courses", listOf(firstRows[0]))
            awaitCondition {
                var opened = false
                onActivity(scenario) { activity ->
                    val list = current(activity).requireView().findViewById<RecyclerView>(R.id.items_list)
                    val adapter = list.adapter as LocalItemListAdapter
                    opened = list.findViewHolderForAdapterPosition(adapter.getAdapterPositionForItemIndex(0))?.itemView?.performLongClick() == true
                }
                opened
            }
            chooseDialogText(context.getString(R.string.playlist_move_to_category))
            onView(withText(R.string.playlist_opening_title)).inRoot(isDialog()).check(doesNotExist())
            chooseDialogText("Music")
            assertState(scenario, first, "courses", "Courses", emptyList())
            assertEquals("courses", PlaylistOpeningPreferences.getLastCategory(context, first))
            assertNull(PlaylistOpeningPreferences.getOpeningCategory(context, first))
            val categories = PlaylistCategories.fromJson(preferences.getString(PlaylistCategories.preferenceKey(first), ""))
            assertTrue(categories.matches("local:${firstRows[0]}", "music"))
            assertFalse(categories.matches("local:${firstRows[0]}", "courses"))
            reopen(scenario)
            assertState(scenario, first, "courses", "Courses", emptyList())
            chooseFilter("Music")
            assertState(scenario, first, "music", "Music", firstRows.take(2))
            chooseFilter(context.getString(R.string.playlist_categories_all))
            assertState(scenario, first, PlaylistCategories.ALL, R.string.playlist_categories_all, firstRows)
        }
        assertEquals(originalOrder, persistedOrder(first))
    }

    @Test
    fun deletingAProfileClearsItsOpeningPreferencesWithoutTouchingTheSurvivor() {
        for (profile in listOf(first, second)) {
            PlaylistOpeningPreferences.setOpeningCategory(context, profile, "courses")
            PlaylistOpeningPreferences.rememberCategory(context, profile, "music")
        }
        // This common metadata cleanup is also invoked by ProfileDeletionManager.
        assertTrue(ProfileManager.deleteProfile(context, first))
        assertNull(ProfileManager.getProfile(context, first))
        assertNull(PlaylistOpeningPreferences.getOpeningCategory(context, first))
        assertEquals(PlaylistCategories.ALL, PlaylistOpeningPreferences.getLastCategory(context, first))
        assertEquals("courses", PlaylistOpeningPreferences.getOpeningCategory(context, second))
        assertEquals("music", PlaylistOpeningPreferences.getLastCategory(context, second))
    }

    @Test
    fun selectedServiceAndExplicitAllSurviveRecreationWithoutLosingMixedOrEmptyPlaylists() {
        val podcast = seedServicePlaylist(first, "Podcast episodes", listOf(ServiceList.Podcasts.serviceId), 40)
        val mixed = seedServicePlaylist(first, "Mixed episodes", listOf(0, ServiceList.Podcasts.serviceId), 50)
        val empty = seedServicePlaylist(first, "Empty playlist", emptyList(), 60)
        database.playlistRemoteDAO().insert(
            PlaylistRemoteEntity(serviceId = 0, orderingName = "YouTube bookmark", url = "https://www.youtube.com/playlist?list=fixture", thumbnailUrl = null, uploader = "Fixture", displayIndex = 70, streamCount = 2, profileId = first)
        )
        val originalOrder = persistedOrder(first)
        val mixedContents = database.playlistStreamDAO().getOrderedStreamsDirectForProfile(first, mixed).map { it.uid }
        val videoNames = listOf("A Course", "A Music", "A Other", "Mixed episodes", "YouTube bookmark")
        val podcastNames = listOf("Podcast episodes", "Mixed episodes")
        val allNames = listOf("A Course", "A Music", "A Other", "Podcast episodes", "Mixed episodes", "Empty playlist", "YouTube bookmark")

        withBookmarks { scenario ->
            assertNames(scenario, videoNames, LibraryServiceScope.FOLLOW_SELECTED)
            onActivity(scenario) { ServiceHelper.setSelectedServiceId(context, ServiceList.Podcasts.serviceId) }
            assertNames(scenario, podcastNames, LibraryServiceScope.FOLLOW_SELECTED)
            scenario.recreate()
            assertNames(scenario, podcastNames, LibraryServiceScope.FOLLOW_SELECTED)

            onView(withId(R.id.playlist_service_filter)).perform(click())
            chooseDialogText(context.getString(R.string.subscription_service_all))
            assertNames(scenario, allNames, LibraryServiceScope.ALL_SERVICES)
            onActivity(scenario) { ServiceHelper.setSelectedServiceId(context, ServiceList.YouTube.serviceId) }
            assertNames(scenario, allNames, LibraryServiceScope.ALL_SERVICES)
            scenario.recreate()
            assertNames(scenario, allNames, LibraryServiceScope.ALL_SERVICES)

            onView(withId(R.id.playlist_service_filter)).perform(click())
            chooseDialogText(context.getString(R.string.library_service_selected_name, ServiceList.YouTube.serviceInfo.name))
            assertNames(scenario, videoNames, LibraryServiceScope.FOLLOW_SELECTED)
            onActivity(scenario) { ServiceHelper.setSelectedServiceId(context, ServiceList.PeerTube.serviceId) }
            assertNames(scenario, emptyList(), LibraryServiceScope.FOLLOW_SELECTED)

            // A restored All choice belongs to this screen's profile, not the next profile.
            onView(withId(R.id.playlist_service_filter)).perform(click())
            chooseDialogText(context.getString(R.string.subscription_service_all))
            assertNames(scenario, allNames, LibraryServiceScope.ALL_SERVICES)
            onActivity(scenario) {
                assertTrue(ProfileManager.setActiveProfile(context, second))
                ServiceHelper.setSelectedServiceId(context, ServiceList.YouTube.serviceId)
            }
            scenario.recreate()
            assertNames(scenario, listOf("B Course", "B Music", "B Other"), LibraryServiceScope.FOLLOW_SELECTED)
        }
        assertEquals(originalOrder, persistedOrder(first))
        assertEquals(mixedContents, database.playlistStreamDAO().getOrderedStreamsDirectForProfile(first, mixed).map { it.uid })
        assertEquals(1, database.playlistStreamDAO().getOrderedStreamsDirectForProfile(first, podcast).size)
        assertTrue(database.playlistStreamDAO().getOrderedStreamsDirectForProfile(first, empty).isEmpty())
    }

    @Test
    fun aServiceDialogCannotChangeTheOldScreenAfterItsProfileWasSwitched() {
        withBookmarks { scenario ->
            assertNames(scenario, listOf("A Course", "A Music", "A Other"), LibraryServiceScope.FOLLOW_SELECTED)
            onActivity(scenario) { activity ->
                current(activity).requireView().findViewById<View>(R.id.playlist_service_filter).performClick()
                assertTrue(ProfileManager.setActiveProfile(context, second))
            }
            chooseDialogText(context.getString(R.string.subscription_service_all))
            onActivity(scenario) { assertEquals(LibraryServiceScope.FOLLOW_SELECTED, current(it).selectedLibraryService) }
            scenario.recreate()
            assertNames(scenario, listOf("B Course", "B Music", "B Other"), LibraryServiceScope.FOLLOW_SELECTED)
        }
    }

    private fun seedPlaylists(profile: String, prefix: String): List<Long> {
        val rows = listOf("Course", "Music", "Other").mapIndexed { index, name ->
            seedServicePlaylist(profile, "$prefix $name", listOf(ServiceList.YouTube.serviceId), (index + 1) * 10L)
        }
        val categories = PlaylistCategories().apply {
            rename("courses", "Courses")
            rename("music", "Music")
            assign("local:${rows[0]}", "courses")
            assign("local:${rows[1]}", "music")
        }
        preferences.edit().putString(PlaylistCategories.preferenceKey(profile), categories.toJson()).commit()
        return rows
    }

    private fun seedServicePlaylist(profile: String, title: String, services: List<Int>, index: Long): Long {
        val streams = services.map { serviceId ->
            database.streamDAO().insert(StreamEntity(serviceId = serviceId, url = "https://example.org/episode/${UUID.randomUUID()}", title = "Episode", streamType = StreamType.AUDIO_STREAM, duration = 60, uploader = "Show"))
        }
        val id = database.playlistDAO().insert(PlaylistEntity(name = title, isThumbnailPermanent = false, thumbnailStreamId = streams.firstOrNull() ?: PlaylistEntity.DEFAULT_THUMBNAIL_ID, displayIndex = index, profileId = profile))
        database.playlistStreamDAO().insertAllForProfile(profile, id, streams.mapIndexed { position, stream -> PlaylistStreamEntity(id, stream, position) })
        return id
    }

    private fun assertNames(scenario: ActivityScenario<MainActivity>, names: List<String>, selection: Int) {
        var observed = "no playlist view"
        awaitCondition({ "Expected service selection=$selection rows=$names; observed $observed" }) {
            var matches = false
            onActivity(scenario) { activity ->
                val fragment = current(activity)
                val adapter = fragment.requireView().findViewById<RecyclerView>(R.id.items_list).adapter as LocalItemListAdapter
                val actual = adapter.itemsList.filterIsInstance<PlaylistLocalItem>().map { it.orderingName }
                observed = "selection=${fragment.selectedLibraryService} rows=$actual"
                matches = fragment.selectedLibraryService == selection && actual == names
            }
            matches
        }
    }

    private fun withBookmarks(block: (ActivityScenario<MainActivity>) -> Unit) {
        val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            try {
                reopen(scenario)
                block(scenario)
            } finally {
                // Remove loading and dialog-owning views before ActivityScenario waits for idle.
                onActivity(scenario) { activity ->
                    activity.supportFragmentManager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
                    val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_holder)
                    if (fragment is BookmarkFragment) {
                        activity.supportFragmentManager.beginTransaction().remove(fragment).commitNowAllowingStateLoss()
                    }
                }
            }
        }
    }

    private fun reopen(scenario: ActivityScenario<MainActivity>) {
        onActivity(scenario) { activity ->
            val manager = activity.supportFragmentManager
            manager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
            NavigationHelper.openBookmarksFragment(manager)
            manager.executePendingTransactions()
        }
    }

    private fun chooseFilter(label: String) {
        onView(withId(R.id.playlist_category_filter)).perform(click())
        chooseDialogText(label)
    }

    private fun openOpeningDialog(scenario: ActivityScenario<MainActivity>, fromManage: Boolean = false) {
        onActivity(scenario) { activity ->
            current(activity).requireView().findViewById<View>(
                if (fromManage) R.id.playlist_category_manage else R.id.playlist_category_filter
            ).performClick()
        }
        chooseDialogText(context.getString(R.string.playlist_opening_title))
    }

    private fun chooseOpening(scenario: ActivityScenario<MainActivity>, label: String, fromManage: Boolean = false) {
        openOpeningDialog(scenario, fromManage)
        chooseDialogText(label)
    }

    private fun chooseDialogText(label: String) {
        onView(withText(label)).inRoot(isDialog()).perform(click())
    }

    private fun assertState(scenario: ActivityScenario<MainActivity>, profile: String, category: String, label: Int, rows: List<Long>) {
        assertState(scenario, profile, category, context.getString(label), rows)
    }

    private fun assertState(scenario: ActivityScenario<MainActivity>, profile: String, category: String, label: String, rows: List<Long>) {
        var observed = "no fragment view"
        awaitCondition({ "Expected profile=$profile category=$category label=$label rows=$rows; observed $observed" }) {
            var matches = false
            onActivity(scenario) { activity ->
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_holder) as? BookmarkFragment
                val view = fragment?.view
                if (view != null) {
                    val adapter = view.findViewById<RecyclerView>(R.id.items_list).adapter as LocalItemListAdapter
                    observed = "profile=${fragment.categoryProfileId} category=${fragment.selectedCategory} " +
                        "label=${view.findViewById<TextView>(R.id.playlist_category_filter).text} " +
                        "rows=${adapter.itemsList.filterIsInstance<PlaylistLocalItem>().map { it.uid }}"
                    matches = fragment.categoryProfileId == profile && fragment.selectedCategory == category &&
                        view.findViewById<TextView>(R.id.playlist_category_filter).text.toString() == label &&
                        adapter.itemsList.filterIsInstance<PlaylistLocalItem>().map { it.uid } == rows
                }
            }
            matches
        }
    }

    private fun current(activity: MainActivity) = activity.supportFragmentManager.findFragmentById(R.id.fragment_holder) as BookmarkFragment

    private fun persistedOrder(profile: String) = database.playlistDAO().getAllDirectForProfile(profile).map { it.uid to it.displayIndex }

    private fun onActivity(scenario: ActivityScenario<MainActivity>, action: (MainActivity) -> Unit) {
        val completed = CountDownLatch(1)
        var failure: Throwable? = null
        mainHandler.post {
            try {
                scenario.onActivity { action(it) }
            } catch (error: Throwable) {
                failure = error
            } finally {
                completed.countDown()
            }
        }
        assertTrue("Playlist main-thread action did not finish", completed.await(5, SECONDS))
        failure?.let { throw it }
    }

    private fun awaitCondition(message: () -> String = { "Playlists did not reach the expected state" }, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        do {
            if (condition()) return
            SystemClock.sleep(25)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError(message())
    }

    private fun restorePreferences() {
        preferences.edit().clear().apply {
            savedPreferences.forEach { (key, value) -> restoreValue(key, value) }
        }.commit()
    }

    @Suppress("UNCHECKED_CAST")
    private fun SharedPreferences.Editor.restoreValue(key: String, value: Any?) {
        when (value) {
            is Boolean -> putBoolean(key, value)
            is String -> putString(key, value)
            is Int -> putInt(key, value)
            is Long -> putLong(key, value)
            is Float -> putFloat(key, value)
            is Set<*> -> putStringSet(key, value as Set<String>)
        }
    }
}
