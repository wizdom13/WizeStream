package org.schabi.newpipe.local.subscription

import android.app.Application
import android.os.Looper
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelStore
import androidx.preference.PreferenceManager
import androidx.room.Room
import io.reactivex.rxjava3.android.plugins.RxAndroidPlugins
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.schedulers.TestScheduler
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.local.subscription.SubscriptionViewModel.SubscriptionState
import org.schabi.newpipe.local.subscription.item.ChannelItem
import org.schabi.newpipe.local.subscription.item.SubscriptionSeparatorItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ServiceHelper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SubscriptionUpdatesTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val profile = ProfileManager.DEFAULT_PROFILE_ID
    private val store = ViewModelStore()
    private val clock = TestScheduler()
    private val rendered = mutableListOf<SubscriptionState>()
    private val observer = Observer<SubscriptionState> { rendered += it }
    private lateinit var database: AppDatabase
    private lateinit var model: SubscriptionViewModel
    private val dao get() = database.subscriptionDAO()
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null

    @Before
    fun setUp() {
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        RxJavaPlugins.setComputationSchedulerHandler { clock }
        RxAndroidPlugins.setMainThreadSchedulerHandler { Schedulers.trampoline() }
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
    }

    @After
    fun tearDown() {
        if (::model.isInitialized) model.stateLiveData.removeObserver(observer)
        store.clear()
        databaseField.set(null, previousDatabase)
        database.close()
        RxJavaPlugins.reset()
        RxAndroidPlugins.reset()
    }

    @Test
    fun unchangedDatabaseInvalidationsDoNotRebuildSubscriptionItems() {
        val first = channel("Alpha")
        val otherProfile = channel("Other", "other-profile")
        observe()
        val initial = state()
        rendered.clear()

        repeat(4) {
            dao.update(first.copy())
            tick()
        }
        dao.update(otherProfile.copy(name = "Renamed elsewhere"))
        tick()

        assertTrue(rendered.isEmpty())
        assertSame(initial, state())
    }

    @Test
    fun changedMetadataMuteStateAndMembershipStillReachTheUi() {
        var channel = channel("Alpha")
        observe()
        var previous = state()

        for (updated in listOf(
            channel.copy(name = "Renamed"),
            channel.copy(avatarUrl = "https://example.com/new-avatar.png", subscriberCount = 42),
            channel.copy(feedMuted = true)
        )) {
            dao.update(updated)
            tick()
            assertNotSame(previous, state())
            assertEquals(listOf(channel.uid), state().subscriptions.map { (it as ChannelItem).id })
            previous = state()
            channel = updated
        }

        val second = channel("Beta")
        tick()
        assertEquals(setOf(channel.uid, second.uid), state().subscriptions.map { (it as ChannelItem).id }.toSet())
        dao.deleteSubscriptionForProfile(profile, channel.serviceId, channel.url!!)
        tick()
        assertEquals(listOf(second.uid), state().subscriptions.map { (it as ChannelItem).id })
    }

    @Test
    fun savedOrderSeparatorsSearchAndProfileChangesRemainIndependentOfSnapshotDeduplication() {
        val alpha = channel("Alpha")
        val beta = channel("Beta", serviceId = 1)
        val foreign = channel("Foreign", "other-profile", serviceId = 3)
        observe()
        model.setServiceFilter(SubscriptionServiceFilter.ALL_SERVICES)
        val saved = listOf(
            SubscriptionLayout.Entry("separator:music", "Music"),
            SubscriptionLayout.Entry(SubscriptionLayout.key(beta)),
            SubscriptionLayout.Entry(SubscriptionLayout.key(alpha))
        )
        SubscriptionLayout(context, profile).save(saved)
        tick()
        assertTrue(state().subscriptions.first() is SubscriptionSeparatorItem)
        assertEquals(listOf(beta.uid, alpha.uid), state().subscriptions.filterIsInstance<ChannelItem>().map { it.id })

        model.setServiceFilter(0)
        tick()
        assertEquals(2, state().subscriptions.size)
        assertTrue(state().subscriptions.first() is SubscriptionSeparatorItem)
        assertEquals(listOf(alpha.uid), state().subscriptions.filterIsInstance<ChannelItem>().map { it.id })
        model.setFilterQuery("Beta")
        tick()
        assertTrue(state().subscriptions.isEmpty())
        assertEquals(listOf(0, 1), state().serviceIds)
        assertEquals(saved, SubscriptionLayout(context, profile).read())
        model.setServiceFilter(1)
        tick()
        assertEquals(1, state().subscriptions.size)
        assertEquals(listOf(beta.uid), state().subscriptions.map { (it as ChannelItem).id })
        model.setFilterQuery("")
        tick()
        assertEquals(2, state().subscriptions.size)
        assertTrue(state().subscriptions.first() is SubscriptionSeparatorItem)
        assertEquals(listOf(beta.uid), state().subscriptions.filterIsInstance<ChannelItem>().map { it.id })
        model.setServiceFilter(SubscriptionServiceFilter.ALL_SERVICES)
        tick()
        assertTrue(state().subscriptions.first() is SubscriptionSeparatorItem)
        assertEquals(listOf(beta.uid, alpha.uid), state().subscriptions.filterIsInstance<ChannelItem>().map { it.id })

        model.setServiceFilter(1)
        tick()
        model.setProfile("other-profile")
        tick()
        assertTrue(state().subscriptions.isEmpty())
        ServiceHelper.setSelectedServiceId(context, 3)
        tick()
        assertEquals(listOf(foreign.uid), state().subscriptions.map { (it as ChannelItem).id })
        assertEquals(listOf(3), state().serviceIds)
    }

    @Test
    fun serviceChoicesTrackHiddenMembershipWithoutRebuildingForHiddenMetadata() {
        val visible = channel("Alpha")
        val hidden = channel("Beta", serviceId = 1)
        channel("Other profile", "other-profile", serviceId = 7)
        observe()
        model.setServiceFilter(0)
        tick()
        val initial = state()
        rendered.clear()

        dao.update(hidden.copy(name = "Renamed hidden channel"))
        tick()
        assertTrue(rendered.isEmpty())
        assertSame(initial, state())

        val newService = channel("Gamma", serviceId = 3)
        tick()
        assertEquals(listOf(visible.uid), state().subscriptions.map { (it as ChannelItem).id })
        assertEquals(listOf(0, 1, 3), state().serviceIds)
        model.setFilterQuery("No channel matches this query")
        tick()
        assertTrue(state().subscriptions.isEmpty())
        assertEquals(listOf(0, 1, 3), state().serviceIds)

        dao.deleteSubscriptionForProfile(profile, hidden.serviceId, hidden.url!!)
        tick()
        assertTrue(state().subscriptions.isEmpty())
        assertEquals(listOf(0, 3), state().serviceIds)
        dao.deleteSubscriptionForProfile(profile, newService.serviceId, newService.url!!)
        tick()
        assertEquals(listOf(0), state().serviceIds)
    }

    @Test
    fun countObserverIgnoresMetadataChangesAndOtherProfilesButTracksAddsAndRemovals() {
        val alpha = channel("Alpha")
        val counts = SubscriptionManager(context, profile).subscriptionCount().test()
        counts.assertValues(1)
        dao.update(alpha.copy(name = "Renamed", feedMuted = true))
        channel("Other", "other-profile")
        tick()
        counts.assertValues(1)

        channel("Beta")
        tick()
        dao.deleteSubscriptionForProfile(profile, alpha.serviceId, alpha.url!!)
        tick()
        counts.assertValues(1, 2, 1).assertNoErrors()
        counts.cancel()
    }

    @Test
    fun alphabeticalModesUpdateVisibleRowsAndPreserveManualSectionsAndPositions() {
        val alpha = channel("Alpha")
        val beta = channel("Beta")
        val gamma = channel("Gamma")
        val zulu = channel("Zulu")
        val saved = listOf(
            SubscriptionLayout.Entry(SubscriptionLayout.key(alpha)),
            SubscriptionLayout.Entry(SubscriptionLayout.key(beta)),
            SubscriptionLayout.Entry("separator:section", "Section"),
            SubscriptionLayout.Entry(SubscriptionLayout.key(zulu)),
            SubscriptionLayout.Entry(SubscriptionLayout.key(gamma))
        )
        val layout = SubscriptionLayout(context, profile)
        layout.save(saved)
        val order = SubscriptionOrderPreferences(context, profile)
        observe()
        model.setServiceFilter(SubscriptionServiceFilter.ALL_SERVICES)
        order.set(SubscriptionOrderPreferences.Mode.ASCENDING)
        tick()
        assertEquals(listOf(alpha.uid, beta.uid, gamma.uid, zulu.uid), state().subscriptions.filterIsInstance<ChannelItem>().map { it.id })
        assertTrue(state().subscriptions[2] is SubscriptionSeparatorItem)
        order.set(SubscriptionOrderPreferences.Mode.DESCENDING)
        tick()
        assertEquals(listOf(beta.uid, alpha.uid, zulu.uid, gamma.uid), state().subscriptions.filterIsInstance<ChannelItem>().map { it.id })
        assertTrue(state().subscriptions[2] is SubscriptionSeparatorItem)
        assertEquals(saved, layout.read())
        order.set(SubscriptionOrderPreferences.Mode.MANUAL)
        tick()
        assertEquals(listOf(alpha.uid, beta.uid, zulu.uid, gamma.uid), state().subscriptions.filterIsInstance<ChannelItem>().map { it.id })
        assertEquals(saved, layout.read())
    }

    @Test
    fun alphabeticalOrderFollowsRenamesAndNewChannelsAndIsIsolatedByProfile() {
        val beta = channel("Beta")
        val delta = channel("Delta")
        val foreignZ = channel("Zulu", "other-profile")
        val foreignA = channel("Alpha", "other-profile")
        SubscriptionOrderPreferences(context, profile).set(SubscriptionOrderPreferences.Mode.ASCENDING)
        SubscriptionOrderPreferences(context, "other-profile").set(SubscriptionOrderPreferences.Mode.DESCENDING)
        observe()
        assertEquals(listOf(beta.uid, delta.uid), state().subscriptions.filterIsInstance<ChannelItem>().map { it.id })
        dao.update(delta.copy(name = "Alpha"))
        val charlie = channel("Charlie")
        tick()
        assertEquals(listOf(delta.uid, beta.uid, charlie.uid), state().subscriptions.filterIsInstance<ChannelItem>().map { it.id })
        model.setFilterQuery("Alpha")
        tick()
        assertEquals(listOf(delta.uid), state().subscriptions.filterIsInstance<ChannelItem>().map { it.id })
        model.setFilterQuery("")
        model.setProfile("other-profile")
        tick()
        assertEquals(listOf(foreignZ.uid, foreignA.uid), state().subscriptions.filterIsInstance<ChannelItem>().map { it.id })
        model.setProfile(profile)
        tick()
        assertEquals(listOf(delta.uid, beta.uid, charlie.uid), state().subscriptions.filterIsInstance<ChannelItem>().map { it.id })
    }

    @Test
    fun defaultFollowsNavigationAndYoutubeModeWhileExplicitChoicesStayIndependent() {
        val regular = channel("Regular")
        val music = channel("Music", mode = SubscriptionEntity.YOUTUBE_MODE_MUSIC)
        val shared = channel("Shared", mode = SubscriptionEntity.YOUTUBE_MODE_ALL)
        val podcast = channel("Podcast", serviceId = ServiceList.Podcasts.serviceId)
        channel("Private podcast", "other-profile", ServiceList.Podcasts.serviceId)
        observe()
        fun ids() = state().subscriptions.filterIsInstance<ChannelItem>().map { it.id }.toSet()
        assertEquals(setOf(regular.uid, shared.uid), ids())

        ServiceHelper.setSelectedServiceId(context, ServiceList.Podcasts.serviceId)
        tick()
        assertEquals(setOf(podcast.uid), ids())
        model.setFilterQuery("Regular")
        tick()
        assertTrue(ids().isEmpty())
        model.setFilterQuery("")
        model.setServiceFilter(SubscriptionServiceFilter.ALL_SERVICES)
        tick()
        assertEquals(setOf(regular.uid, music.uid, shared.uid, podcast.uid), ids())
        ServiceHelper.setYoutubeMusicMode(context)
        tick()
        assertEquals(setOf(regular.uid, music.uid, shared.uid, podcast.uid), ids())

        model.setServiceFilter(0)
        tick()
        assertEquals(setOf(regular.uid, music.uid, shared.uid), ids())
        model.setServiceFilter(SubscriptionServiceFilter.FOLLOW_SELECTED)
        tick()
        assertEquals(setOf(music.uid, shared.uid), ids())
        ServiceHelper.setSelectedServiceId(context, ServiceList.Podcasts.serviceId)
        tick()
        assertEquals(setOf(podcast.uid), ids())
        dao.deleteSubscriptionForProfile(profile, podcast.serviceId, podcast.url!!)
        tick()
        assertTrue("An empty selected service must never broaden to All", ids().isEmpty())
        assertEquals(listOf(0), state().serviceIds)
    }

    private fun observe() {
        model = SubscriptionViewModel(context)
        store.put("subscriptions", model)
        model.stateLiveData.observeForever(observer)
        tick()
    }

    private fun tick() {
        shadowOf(Looper.getMainLooper()).idle()
        clock.advanceTimeBy(1, TimeUnit.SECONDS)
    }

    private fun state() = requireNotNull(model.stateLiveData.value) as SubscriptionState.LoadedState

    private fun channel(name: String, profileId: String = profile, serviceId: Int = 0, mode: Int = SubscriptionEntity.YOUTUBE_MODE_REGULAR): SubscriptionEntity = SubscriptionEntity(
        serviceId = serviceId,
        url = "https://example.com/$name",
        name = name,
        profileId = profileId,
        youtubeModeMask = mode
    ).apply { uid = dao.insert(this) }
}
