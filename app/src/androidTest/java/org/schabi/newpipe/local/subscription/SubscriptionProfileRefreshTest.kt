package org.schabi.newpipe.local.subscription

import android.app.Application
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isChecked
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xwray.groupie.Group
import com.xwray.groupie.GroupAdapter
import com.xwray.groupie.Item
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.about.AboutActivity
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.feed.model.FeedLastUpdatedEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.databinding.FragmentSubscriptionBinding
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.local.subscription.SubscriptionViewModel.SubscriptionState
import org.schabi.newpipe.local.subscription.item.ChannelItem
import org.schabi.newpipe.local.subscription.item.FeedGroupCardGridItem
import org.schabi.newpipe.local.subscription.item.SearchNoResultsPlaceholderItem
import org.schabi.newpipe.local.subscription.item.SubscriptionChannelsHeader
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.testUtil.TestDatabase
import org.schabi.newpipe.util.ServiceHelper

@RunWith(AndroidJUnit4::class)
class SubscriptionProfileRefreshTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val viewModelStore = ViewModelStore()
    private lateinit var database: AppDatabase
    private lateinit var studyProfileId: String
    private lateinit var previousProfileId: String
    private var previousService: String? = null
    private var previousGroupListViewMode: Boolean? = null
    private var previousSubscriptionLayout: String? = null
    private var previousChannelsCollapsed: Boolean? = null
    private val layoutKey = "subscription_layout_${ProfileManager.DEFAULT_PROFILE_ID}"
    private val collapseKey = "subscription_channels_collapsed_${ProfileManager.DEFAULT_PROFILE_ID}"

    @Before
    fun setUp() {
        database = TestDatabase.createReplacingNewPipeDatabase()
        previousProfileId = ProfileManager.getActiveProfileId(context)
        previousService = preferences.getString(context.getString(R.string.current_service_key), null)
        previousGroupListViewMode = SubscriptionGroupViewPreferences.getListViewMode(context)
        previousSubscriptionLayout = preferences.getString(layoutKey, null)
        previousChannelsCollapsed = if (preferences.contains(collapseKey)) preferences.getBoolean(collapseKey, false) else null
        preferences.edit().remove(SubscriptionGroupViewPreferences.KEY).remove(layoutKey).remove(collapseKey).commit()
        studyProfileId = requireNotNull(
            ProfileManager.createProfile(context, "Study ${UUID.randomUUID().toString().take(8)}")
        ).id
        ProfileManager.setActiveProfile(context, ProfileManager.DEFAULT_PROFILE_ID)
        ServiceHelper.setSelectedServiceId(context, 0)
    }

    @After
    fun tearDown() {
        try {
            instrumentation.runOnMainSync { viewModelStore.clear() }
            ProfileManager.deleteProfile(context, studyProfileId)
            ProfileManager.setActiveProfile(context, previousProfileId)
            val editor = preferences.edit()
                .putString(context.getString(R.string.current_service_key), previousService)
                .putString(layoutKey, previousSubscriptionLayout)
                .remove(collapseKey)
                .remove(SubscriptionGroupViewPreferences.KEY)
            previousGroupListViewMode?.let { editor.putBoolean(SubscriptionGroupViewPreferences.KEY, it) }
            previousChannelsCollapsed?.let { editor.putBoolean(collapseKey, it) }
            editor.commit()
        } finally {
            if (::database.isInitialized) TestDatabase.closeReplacingNewPipeDatabase(database)
        }
    }

    @Test
    fun attentionLinkShowsOnlyFailedChannelsAndUpdatesOnRecovery() {
        val profile = ProfileManager.DEFAULT_PROFILE_ID
        val neverChecked = addChannel(profile, "New")
        val failed = addChannel(profile, "Unavailable", serviceId = 3)
        val foreign = addChannel(studyProfileId, "Other profile")
        val feed = database.feedDAO()
        for (id in listOf(failed, foreign)) {
            feed.setLastUpdatedForSubscription(FeedLastUpdatedEntity(id, 1, null))
        }
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val review = SubscriptionFragment.forAttention(profile).apply { useAsFrontPage(true) }
                activity.supportFragmentManager.beginTransaction().add(android.R.id.content, review, FRAGMENT_TAG).commitNow()
            }
            awaitBrowseRows(scenario, listOf(failed))
            scenario.onActivity { activity ->
                binding(activity).itemsList.scrollToPosition(browseItems(activity).indexOfFirst { it is ChannelItem })
            }
            awaitActivity(scenario, "The failed channel was not clickable") { activity ->
                val row = browseItems(activity).indexOfFirst { it is ChannelItem }
                binding(activity).itemsList.findViewHolderForAdapterPosition(row)?.itemView?.performClick() == true
            }
            onView(withText(R.string.feed_attention_open)).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText(R.string.unsubscribe)).inRoot(isDialog()).perform(click())
            onView(withText(context.getString(R.string.feed_attention_unsubscribe, "Unavailable"))).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText(R.string.cancel)).inRoot(isDialog()).perform(click())
            assertTrue(database.subscriptionDAO().getSubscriptionForProfile(profile, failed) != null)
            clickHeaderAction(scenario, R.id.channels_header_attention)
            awaitBrowseRows(scenario, listOf(neverChecked, failed))
            clickHeaderAction(scenario, R.id.channels_header_attention)
            awaitBrowseRows(scenario, listOf(failed))
            scenario.recreate()
            awaitBrowseRows(scenario, listOf(failed))
            feed.setLastUpdatedForSubscription(FeedLastUpdatedEntity(failed, 1, java.time.OffsetDateTime.now()))
            awaitBrowseRows(scenario, emptyList())
            clickHeaderAction(scenario, R.id.channels_header_attention)
            awaitBrowseRows(scenario, listOf(neverChecked, failed))
        }
    }

    @Test
    fun recreationRebindsRetainedFragmentViewModelInBothDirections() {
        val defaultChannel = addChannel(ProfileManager.DEFAULT_PROFILE_ID, "Default channel")
        val defaultGroup = addGroup(ProfileManager.DEFAULT_PROFILE_ID, "Default group")
        val studyChannel = addChannel(studyProfileId, "Study channel")
        val studyGroup = addGroup(studyProfileId, "Study group")

        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            lateinit var retainedViewModel: SubscriptionViewModel
            scenario.onActivity { activity ->
                val fragment = SubscriptionFragment().apply { useAsFrontPage(true) }
                activity.supportFragmentManager.beginTransaction()
                    .add(android.R.id.content, fragment, FRAGMENT_TAG)
                    .commitNow()
                retainedViewModel = ViewModelProvider(fragment)[SubscriptionViewModel::class.java]
            }
            awaitRows(retainedViewModel, listOf(defaultChannel), listOf(defaultGroup))

            assertTrue(ProfileManager.setActiveProfile(context, studyProfileId))
            scenario.recreate()
            assertRetainedViewModel(scenario, retainedViewModel)
            awaitRows(retainedViewModel, listOf(studyChannel), listOf(studyGroup))

            // Subscribing while Study is selected must update Study's live query.
            val newStudyChannel = addChannel(studyProfileId, "Another study channel")
            awaitRows(retainedViewModel, listOf(studyChannel, newStudyChannel), listOf(studyGroup))

            assertTrue(ProfileManager.setActiveProfile(context, ProfileManager.DEFAULT_PROFILE_ID))
            scenario.recreate()
            assertRetainedViewModel(scenario, retainedViewModel)
            awaitRows(retainedViewModel, listOf(defaultChannel), listOf(defaultGroup))
        }
    }

    @Test
    fun switchingToEmptyProfileClearsCachedRowsAndKeepsFiltersAndLiveUpdates() {
        val defaultChannel = addChannel(ProfileManager.DEFAULT_PROFILE_ID, "Matching channel")
        val defaultGroup = addGroup(ProfileManager.DEFAULT_PROFILE_ID, "Matching group")
        lateinit var viewModel: SubscriptionViewModel
        instrumentation.runOnMainSync {
            viewModel = SubscriptionViewModel(context)
            viewModelStore.put("subscriptions", viewModel)
            viewModel.setFilterQuery("matching")
            viewModel.setListViewMode(false)
        }
        awaitRows(viewModel, listOf(defaultChannel), listOf(defaultGroup))

        instrumentation.runOnMainSync {
            viewModel.setProfile(studyProfileId)
            assertEquals(SubscriptionState.LoadedState(emptyList()), viewModel.stateLiveData.value)
            assertEquals(Pair(emptyList<Group>(), false), viewModel.feedGroupsLiveData.value)
        }

        // Invalidate both tables for the previous profile as well as the newly selected one.
        val newDefaultChannel = addChannel(ProfileManager.DEFAULT_PROFILE_ID, "Matching new default")
        val newDefaultGroup = addGroup(ProfileManager.DEFAULT_PROFILE_ID, "Matching new default")
        val studyChannel = addChannel(studyProfileId, "Matching study channel")
        val studyGroup = addGroup(studyProfileId, "Matching study group")
        addChannel(studyProfileId, "Unrelated channel")
        addChannel(studyProfileId, "Matching other service", serviceId = 1)
        addChannel(studyProfileId, "Matching music channel", youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_MUSIC)
        addGroup(studyProfileId, "Unrelated group")
        awaitRows(viewModel, listOf(studyChannel), listOf(studyGroup))
        instrumentation.runOnMainSync {
            val groups = requireNotNull(viewModel.feedGroupsLiveData.value)
            assertEquals(false, groups.second)
            assertTrue(groups.first.single() is FeedGroupCardGridItem)
            viewModel.setProfile(ProfileManager.DEFAULT_PROFILE_ID)
        }
        awaitRows(
            viewModel,
            listOf(defaultChannel, newDefaultChannel),
            listOf(defaultGroup, newDefaultGroup)
        )
    }

    @Test
    fun subscriptionLibraryFollowsNavigationUnlessAllIsExplicitlySelected() {
        val profile = ProfileManager.DEFAULT_PROFILE_ID
        val youtube = addChannel(profile, "YouTube")
        val peertube = addChannel(profile, "PeerTube", serviceId = 3)
        val music = addChannel(profile, "Music", youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_MUSIC)
        addChannel(studyProfileId, "Other profile", serviceId = 3)
        lateinit var viewModel: SubscriptionViewModel
        instrumentation.runOnMainSync {
            viewModel = SubscriptionViewModel(context)
            viewModelStore.put("subscriptions", viewModel)
        }
        val expected = listOf(youtube, peertube, music)
        awaitRows(viewModel, listOf(youtube), emptyList())
        instrumentation.runOnMainSync {
            ServiceHelper.setSelectedServiceId(context, 3)
            viewModel.setFilterQuery("PeerTube")
        }
        awaitRows(viewModel, listOf(peertube), emptyList())
        instrumentation.runOnMainSync { viewModel.setFilterQuery("") }
        awaitRows(viewModel, listOf(peertube), emptyList())
        instrumentation.runOnMainSync { viewModel.setServiceFilter(SubscriptionServiceFilter.ALL_SERVICES) }
        awaitRows(viewModel, expected, emptyList())
        instrumentation.runOnMainSync { ServiceHelper.setYoutubeMusicMode(context) }
        awaitRows(viewModel, expected, emptyList())
        instrumentation.runOnMainSync { viewModel.setServiceFilter(SubscriptionServiceFilter.FOLLOW_SELECTED) }
        awaitRows(viewModel, listOf(music), emptyList())
    }

    @Test
    fun serviceDialogCombinesWithSearchAndRestoresTheEditorOnlyWithinTheSameProfile() {
        val profile = ProfileManager.DEFAULT_PROFILE_ID
        val regular = addChannel(profile, "Matching regular")
        val music = addChannel(profile, "Matching music", youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_MUSIC)
        val peer = addChannel(profile, "Matching PeerTube", serviceId = 3)
        val otherPeer = addChannel(profile, "Other PeerTube", serviceId = 3)
        val matchingGroup = addGroup(profile, "Matching group")
        val otherGroup = addGroup(profile, "Other group")
        addChannel(studyProfileId, "Study YouTube")
        val studyPeer = addChannel(studyProfileId, "Study PeerTube", serviceId = 3)
        val studyGroup = addGroup(studyProfileId, "Study group")
        ServiceHelper.setSelectedServiceId(context, 3)

        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            val viewModel = installFragment(scenario)
            awaitRows(viewModel, listOf(peer, otherPeer), listOf(matchingGroup, otherGroup))
            clickHeaderAction(scenario, R.id.channels_header_collapse)
            awaitActivity(scenario, "The channels did not collapse") { browseItems(it).none { item -> item is ChannelItem } }
            clickHeaderAction(scenario, R.id.channels_header_filter)
            onView(withText(context.getString(R.string.library_service_selected_name, "PeerTube"))).inRoot(isDialog()).check(matches(isChecked()))
            onView(withText("YouTube")).inRoot(isDialog()).perform(click())
            awaitRows(viewModel, listOf(regular, music), listOf(matchingGroup, otherGroup))
            awaitBrowseRows(scenario, listOf(regular, music))
            assertEquals("A library choice must not change the browsing service", 3, ServiceHelper.getSelectedServiceId(context))

            scenario.onActivity { fragment(it).setContextualSearchQuery("No channel matches this query") }
            awaitRows(viewModel, emptyList(), emptyList())
            assertEquals(listOf(0, 3), (viewModel.stateLiveData.value as SubscriptionState.LoadedState).serviceIds)
            clickHeaderAction(scenario, R.id.channels_header_filter)
            onView(withText(R.string.subscription_service_all)).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("YouTube")).inRoot(isDialog()).check(matches(isChecked()))
            onView(withText("PeerTube")).inRoot(isDialog()).perform(click())
            scenario.onActivity { fragment(it).setContextualSearchQuery("Matching") }
            awaitRows(viewModel, listOf(peer), listOf(matchingGroup))

            clickHeaderAction(scenario, R.id.channels_header_edit)
            awaitEditorRows(scenario, listOf("Matching PeerTube"))
            scenario.onActivity { fragment(it).setContextualSearchQuery("") }
            awaitRows(viewModel, listOf(peer, otherPeer), listOf(matchingGroup, otherGroup))
            awaitEditorRows(scenario, listOf("Matching PeerTube", "Other PeerTube"))
            scenario.recreate()
            assertRetainedViewModel(scenario, viewModel)
            awaitRows(viewModel, listOf(peer, otherPeer), listOf(matchingGroup, otherGroup))
            awaitEditorRows(scenario, listOf("Matching PeerTube", "Other PeerTube"))
            scenario.onActivity { activity ->
                assertEquals(3, fragment(activity).selectedServiceId)
                val header = binding(activity).subscriptionSortList.findViewById<View>(R.id.channels_header_filter)
                assertTrue(header.isSelected)
                assertEquals(activity.getString(R.string.subscription_service_filter_active, "PeerTube"), header.contentDescription)
            }

            clickHeaderAction(scenario, R.id.channels_header_filter)
            onView(withText("PeerTube")).inRoot(isDialog()).check(matches(isChecked()))
            onView(withText("YouTube")).inRoot(isDialog()).perform(click())
            awaitRows(viewModel, listOf(regular, music), listOf(matchingGroup, otherGroup))
            awaitEditorRows(scenario, listOf("Matching music", "Matching regular"))
            clickHeaderAction(scenario, R.id.channels_header_edit)
            awaitBrowseRows(scenario, listOf(regular, music))
            clickHeaderAction(scenario, R.id.channels_header_edit)
            awaitEditorRows(scenario, listOf("Matching music", "Matching regular"))

            assertTrue(ProfileManager.setActiveProfile(context, studyProfileId))
            scenario.recreate()
            assertRetainedViewModel(scenario, viewModel)
            awaitRows(viewModel, listOf(studyPeer), listOf(studyGroup))
            awaitBrowseRows(scenario, listOf(studyPeer))
            scenario.onActivity { activity ->
                assertEquals(SubscriptionServiceFilter.FOLLOW_SELECTED, fragment(activity).selectedServiceId)
                assertFalse(binding(activity).subscriptionSortPanel.isShown)
            }
            assertEquals(3, ServiceHelper.getSelectedServiceId(context))
        }
    }

    @Test
    fun deletingTheSelectedServicesLastChannelKeepsTheChoiceAndAnEmptyView() {
        val profile = ProfileManager.DEFAULT_PROFILE_ID
        val youtube = addChannel(profile, "Unrelated YouTube")
        val peer = addChannel(profile, "Matching PeerTube", serviceId = 3)
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            val viewModel = installFragment(scenario)
            awaitRows(viewModel, listOf(youtube), emptyList())
            clickHeaderAction(scenario, R.id.channels_header_filter)
            onView(withText("PeerTube")).inRoot(isDialog()).perform(click())
            scenario.onActivity { fragment(it).setContextualSearchQuery("Matching") }
            awaitRows(viewModel, listOf(peer), emptyList())
            awaitBrowseRows(scenario, listOf(peer))

            database.subscriptionDAO().delete(database.subscriptionDAO().getSubscription(peer))
            awaitActivity(scenario, "The removed service left a stale displayed channel") { activity ->
                val rows = browseItems(activity)
                fragment(activity).selectedServiceId == 3 &&
                    rows.none { it is ChannelItem } && rows.any { it is SearchNoResultsPlaceholderItem }
            }
            awaitRows(viewModel, emptyList(), emptyList())
            assertEquals(listOf(0), (viewModel.stateLiveData.value as SubscriptionState.LoadedState).serviceIds)
            clickHeaderAction(scenario, R.id.channels_header_filter)
            onView(withText("PeerTube")).inRoot(isDialog()).check(matches(isChecked()))
            onView(withText(R.string.cancel)).inRoot(isDialog()).perform(click())
            scenario.onActivity { fragment(it).setContextualSearchQuery("") }
            awaitRows(viewModel, emptyList(), emptyList())
            clickHeaderAction(scenario, R.id.channels_header_filter)
            onView(withText(R.string.subscription_service_all)).inRoot(isDialog()).perform(click())
            awaitRows(viewModel, listOf(youtube), emptyList())
        }
    }

    @Test
    fun selectedProviderAndModeFollowRecreationInBrowseAndEditorWhileExplicitAllPersists() {
        val profile = ProfileManager.DEFAULT_PROFILE_ID
        val youtube = addChannel(profile, "YouTube fixture")
        val music = addChannel(profile, "Music fixture", youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_MUSIC)
        val podcast = addChannel(profile, "Podcast fixture", serviceId = ServiceList.Podcasts.serviceId)
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            val viewModel = installFragment(scenario)
            awaitRows(viewModel, listOf(youtube), emptyList())
            awaitBrowseRows(scenario, listOf(youtube))
            clickHeaderAction(scenario, R.id.channels_header_edit)
            awaitEditorRows(scenario, listOf("YouTube fixture"))
            instrumentation.runOnMainSync { ServiceHelper.setSelectedServiceId(context, ServiceList.Podcasts.serviceId) }
            scenario.recreate()
            assertRetainedViewModel(scenario, viewModel)
            awaitRows(viewModel, listOf(podcast), emptyList())
            awaitEditorRows(scenario, listOf("Podcast fixture"))
            scenario.onActivity { activity ->
                assertEquals(SubscriptionServiceFilter.FOLLOW_SELECTED, fragment(activity).selectedServiceId)
                assertEquals("1", binding(activity).subscriptionSortList.findViewById<TextView>(R.id.channels_header_count).text.toString())
            }
            val podcastUrl = requireNotNull(database.subscriptionDAO().getSubscription(podcast).url)
            scenario.onActivity { fragment(it).setContextualSearchQuery(podcastUrl) }
            awaitRows(viewModel, listOf(podcast), emptyList())
            awaitEditorRows(scenario, listOf("Podcast fixture"))
            scenario.onActivity { activity ->
                assertEquals("1", binding(activity).subscriptionSortList.findViewById<TextView>(R.id.channels_header_count).text.toString())
            }
            clickHeaderAction(scenario, R.id.channels_header_edit)
            awaitBrowseRows(scenario, listOf(podcast))
            scenario.onActivity { fragment(it).setContextualSearchQuery("") }
            clickHeaderAction(scenario, R.id.channels_header_edit)
            instrumentation.runOnMainSync { ServiceHelper.setYoutubeMusicMode(context) }
            scenario.recreate()
            awaitRows(viewModel, listOf(music), emptyList())
            awaitEditorRows(scenario, listOf("Music fixture"))
            clickHeaderAction(scenario, R.id.channels_header_filter)
            onView(withText(R.string.subscription_service_all)).inRoot(isDialog()).perform(click())
            awaitRows(viewModel, listOf(youtube, music, podcast), emptyList())
            instrumentation.runOnMainSync { ServiceHelper.setSelectedServiceId(context, ServiceList.Podcasts.serviceId) }
            scenario.recreate()
            awaitRows(viewModel, listOf(youtube, music, podcast), emptyList())
            awaitEditorRows(scenario, listOf("YouTube fixture", "Music fixture", "Podcast fixture"))
            scenario.onActivity { activity ->
                assertEquals(SubscriptionServiceFilter.ALL_SERVICES, fragment(activity).selectedServiceId)
                assertEquals("3", binding(activity).subscriptionSortList.findViewById<TextView>(R.id.channels_header_count).text.toString())
            }
        }
    }

    private fun installFragment(scenario: ActivityScenario<AboutActivity>): SubscriptionViewModel {
        lateinit var viewModel: SubscriptionViewModel
        scenario.onActivity { activity ->
            val fragment = SubscriptionFragment().apply { useAsFrontPage(true) }
            activity.supportFragmentManager.beginTransaction().add(android.R.id.content, fragment, FRAGMENT_TAG).commitNow()
            viewModel = ViewModelProvider(fragment)[SubscriptionViewModel::class.java]
        }
        return viewModel
    }

    private fun fragment(activity: AboutActivity) = activity.supportFragmentManager.findFragmentByTag(FRAGMENT_TAG) as SubscriptionFragment

    private fun binding(activity: AboutActivity) = FragmentSubscriptionBinding.bind(fragment(activity).requireView())

    private fun browseItems(activity: AboutActivity): List<Item<*>> {
        val adapter = binding(activity).itemsList.adapter as GroupAdapter<*>
        return (0 until adapter.itemCount).map(adapter::getItem)
    }

    private fun clickHeaderAction(scenario: ActivityScenario<AboutActivity>, actionId: Int) {
        scenario.onActivity { activity ->
            val binding = binding(activity)
            if (binding.subscriptionSortPanel.isShown) {
                binding.subscriptionSortList.scrollToPosition(0)
            } else {
                val position = browseItems(activity).indexOfFirst { it is SubscriptionChannelsHeader }
                assertTrue("The channels header must remain available", position >= 0)
                binding.itemsList.scrollToPosition(position)
            }
        }
        awaitActivity(scenario, "The channels header action did not become visible") { activity ->
            val binding = binding(activity)
            val list = if (binding.subscriptionSortPanel.isShown) binding.subscriptionSortList else binding.itemsList
            list.findViewById<View>(actionId)?.isShown == true
        }
        scenario.onActivity { activity ->
            val binding = binding(activity)
            val list = if (binding.subscriptionSortPanel.isShown) binding.subscriptionSortList else binding.itemsList
            assertTrue(list.findViewById<View>(actionId).performClick())
        }
    }

    private fun awaitBrowseRows(scenario: ActivityScenario<AboutActivity>, expected: List<Long>) {
        awaitActivity(scenario, "The browse adapter did not display the expected channels") { activity ->
            binding(activity).itemsList.isShown && browseItems(activity).filterIsInstance<ChannelItem>().map { it.id }.sorted() == expected.sorted()
        }
    }

    private fun awaitEditorRows(scenario: ActivityScenario<AboutActivity>, expected: List<String>) {
        scenario.onActivity { binding(it).subscriptionSortList.scrollToPosition(0) }
        awaitActivity(scenario, "The editor did not display the filtered channels") { activity ->
            val list = binding(activity).subscriptionSortList
            list.isShown && list.adapter?.itemCount == expected.size + 1 &&
                list.findViewById<View>(R.id.channels_header_filter)?.isShown == true &&
                expected.indices.mapNotNull { index ->
                    list.findViewHolderForAdapterPosition(index + 1)?.itemView?.findViewById<TextView>(R.id.sort_label)?.text?.toString()
                }.sorted() == expected.sorted()
        }
    }

    private fun awaitActivity(scenario: ActivityScenario<AboutActivity>, message: String, predicate: (AboutActivity) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            scenario.onActivity { ready = predicate(it) }
            if (ready) return
            SystemClock.sleep(25)
        }
        throw AssertionError(message)
    }

    private fun assertRetainedViewModel(
        scenario: ActivityScenario<AboutActivity>,
        expected: SubscriptionViewModel
    ) {
        scenario.onActivity { activity ->
            val fragment = requireNotNull(activity.supportFragmentManager.findFragmentByTag(FRAGMENT_TAG))
            assertSame(expected, ViewModelProvider(fragment)[SubscriptionViewModel::class.java])
        }
    }

    private fun addChannel(
        profileId: String,
        name: String,
        serviceId: Int = 0,
        youtubeModeMask: Int = SubscriptionEntity.YOUTUBE_MODE_REGULAR
    ): Long = database.subscriptionDAO().insert(
        SubscriptionEntity(
            serviceId = serviceId,
            url = "https://example.com/channel/${UUID.randomUUID()}",
            name = name,
            profileId = profileId,
            youtubeModeMask = youtubeModeMask
        )
    )

    private fun addGroup(profileId: String, name: String): Long = database.feedGroupDAO().insert(
        FeedGroupEntity(uid = 0, name = name, icon = FeedGroupIcon.EDUCATION, profileId = profileId)
    )

    private fun awaitRows(viewModel: SubscriptionViewModel, channels: List<Long>, groups: List<Long>) {
        awaitValue(viewModel.stateLiveData) { state ->
            state is SubscriptionState.LoadedState && itemIds(state.subscriptions) == channels.sorted()
        }
        awaitValue(viewModel.feedGroupsLiveData) { itemIds(it.first) == groups.sorted() }
    }

    private fun itemIds(groups: List<Group>): List<Long> = groups.map { it.getItem(0).id }.sorted()

    private fun <T> awaitValue(liveData: LiveData<T>, predicate: (T) -> Boolean) {
        val received = CountDownLatch(1)
        val observer = Observer<T> { value ->
            if (predicate(value)) received.countDown()
        }
        try {
            instrumentation.runOnMainSync { liveData.observeForever(observer) }
            assertTrue("Expected profile rows; last value: ${liveData.value}", received.await(10, TimeUnit.SECONDS))
        } finally {
            instrumentation.runOnMainSync { liveData.removeObserver(observer) }
        }
    }

    companion object {
        private const val FRAGMENT_TAG = "profile-subscriptions"
    }
}
