/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.preference.PreferenceManager
import androidx.room.Room
import com.xwray.groupie.GroupieAdapter
import io.reactivex.rxjava3.android.plugins.RxAndroidPlugins
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.schedulers.TestScheduler
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.spy
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.BaseFragment
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.FeedEntity
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.databinding.FragmentFeedBinding
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.feed.service.FeedEventManager
import org.schabi.newpipe.local.subscription.FeedGroupIcon
import org.schabi.newpipe.util.ContentBlockingHelper
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.StreamFilterSelection
import org.schabi.newpipe.util.StreamListFilter

/** Exercises the Room query and the displayed filter together, including updates after opening. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FeedVisibilityQueryTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val clock = TestScheduler()
    private val store = ViewModelStore()
    private val owner = TestOwner()
    private val scope = FeedScope(0, SubscriptionEntity.YOUTUBE_MODE_REGULAR)
    private val now = OffsetDateTime.now()
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null
    private lateinit var database: AppDatabase
    private lateinit var model: FeedViewModel
    private var subscription = 0L
    private var selection = StreamFilterSelection.parse("")

    @Before
    fun setUp() {
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        RxJavaPlugins.setComputationSchedulerHandler { clock }
        RxAndroidPlugins.setMainThreadSchedulerHandler { Schedulers.trampoline() }
        preferences.edit().clear().commit()
        setDefaults(false, false, false)
        ServiceHelper.setSelectedServiceId(context, 0)
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
        subscription = database.subscriptionDAO().insert(SubscriptionEntity(serviceId = 0, url = "https://example.com/channel", name = "Channel"))
        owner.lifecycle.currentState = Lifecycle.State.STARTED
        FeedEventManager.reset(scope)
    }

    @After
    fun tearDown() {
        owner.lifecycle.currentState = Lifecycle.State.DESTROYED
        store.clear()
        FeedEventManager.reset(scope)
        databaseField.set(null, previousDatabase)
        database.close()
        RxJavaPlugins.reset()
        RxAndroidPlugins.reset()
    }

    @Test
    fun upcomingFlagAndDateFallbackAgreeBeforeAndAfterAnExplicitChipOverridesDefaults() {
        seed(
            stream(1, true, now.plusDays(1)),
            stream(2, false, now.plusDays(1)),
            stream(3, null, now.plusDays(1)),
            stream(4, true, null),
            stream(5, true, now.minusDays(1)),
            stream(6, null, now.minusDays(1))
        )
        open()
        assertEquals(setOf(2L, 6L), displayed())
        select("UPCOMING")
        assertEquals(setOf(1L, 3L, 4L, 5L), displayed())
        select("VIDEOS")
        assertEquals(setOf(2L, 6L), displayed())
        select("")
        assertEquals(setOf(2L, 6L), displayed())
    }

    @Test
    fun visibilityDialogPreferenceChangesRefreshTheAlreadyOpenQuery() {
        seed(stream(1, true, null), stream(2, false, now.minusDays(1)))
        open()
        assertEquals(setOf(2L), displayed())
        setDefaults(false, false, true)
        model.updateVisibility()
        tick()
        assertEquals(setOf(1L, 2L), displayed())
        setDefaults(false, false, false)
        model.updateVisibility()
        tick()
        assertEquals(setOf(2L), displayed())
    }

    @Test
    fun explicitWatchChipsRecoverRowsExcludedByBothWatchDefaults() {
        seed(stream(1), stream(2), stream(3))
        listOf(2L to 100_000L, 3L to 50_000L).forEach { (id, progress) ->
            database.streamHistoryDAO().insert(StreamHistoryEntity(id, now, 1))
            database.streamStateDAO().upsert(StreamStateEntity(id, progress))
        }
        open()
        assertEquals(setOf(1L), displayed())
        select("WATCHED")
        assertEquals(setOf(2L), displayed())
        select("PARTIALLY_WATCHED")
        assertEquals(setOf(3L), displayed())
        select("UNWATCHED")
        assertEquals(setOf(1L), displayed())
        select("")
        assertEquals(setOf(1L), displayed())
    }

    @Test
    fun disablingQuickFiltersRestoresDefaultsAndRestartsTheBoundedQuery() {
        seed(*((1L..520L).map { stream(it, true, now.plusDays(1)) } + (521L..1120L).map { stream(it) }).toTypedArray())
        open()
        val quick = FeedQuickFilterState(preferences, SubscriptionEntity.DEFAULT_PROFILE_ID, -1)
        selection = quick.selection("UPCOMING")
        model.updateVisibility(selection)
        tick()
        assertEquals(500, displayed().size)
        model.loadMoreCachedItems()
        tick()
        assertEquals(520, displayed().size)
        quick.enabled = false
        selection = quick.selection("UPCOMING")
        model.updateVisibility(selection)
        tick()
        assertEquals(500, state().items.size)
        assertEquals(500, displayed().size)
        assertEquals(true, displayed().all { it > 520 })
    }

    @Test
    fun switchingGroupsRestoresTheirSavedChipsAndUpdatesSqlWithoutAnotherTapOrResume() {
        seed(stream(1, true), stream(2), stream(3), stream(4))
        listOf(2L to 100_000L, 3L to 50_000L).forEach { (id, progress) ->
            database.streamHistoryDAO().insert(StreamHistoryEntity(id, now, 1))
            database.streamStateDAO().upsert(StreamStateEntity(id, progress))
        }
        open()
        assertEquals(setOf(4L), displayed())
        val binding = FragmentFeedBinding.inflate(LayoutInflater.from(ContextThemeWrapper(context, R.style.LightTheme)))
        val adapter = GroupieAdapter()
        binding.itemsList.adapter = adapter
        val fragment = spy(FeedFragment())
        doReturn(binding.root.context).`when`(fragment).context
        mapOf("_feedBinding" to binding, "viewModel" to model, "groupAdapter" to adapter).forEach { (name, value) ->
            FeedFragment::class.java.getDeclaredField(name).apply { isAccessible = true }.set(fragment, value)
        }
        BaseFragment::class.java.getDeclaredField("activity").apply { isAccessible = true }.set(fragment, mock(AppCompatActivity::class.java))
        val change = FeedFragment::class.java.getDeclaredMethod("selectFeedGroup", Long::class.javaPrimitiveType, String::class.java).apply { isAccessible = true }
        listOf("UPCOMING" to 1L, "WATCHED" to 2L, "PARTIALLY_WATCHED" to 3L, "" to 4L).forEach { (saved, expected) ->
            val group = if (saved.isEmpty()) {
                FeedGroupEntity.GROUP_ALL_ID
            } else {
                database.feedGroupDAO().insert(FeedGroupEntity(0, saved, FeedGroupIcon.ALL)).also {
                    database.feedGroupDAO().updateSubscriptionsForGroupForProfile(SubscriptionEntity.DEFAULT_PROFILE_ID, it, listOf(subscription))
                }
            }
            preferences.edit().putString(FeedFragment.streamFilterPreferenceKey(group), saved).commit()
            change.invoke(fragment, group, saved)
            selection = StreamFilterSelection.parse(fragment.selectedStreamFilters)
            tick()
            assertEquals(setOf(expected), displayed())
        }
        binding.itemsList.adapter = null
    }

    private fun open() {
        model = FeedViewModel(context, initialShowPlayedItems = false, initialShowPartiallyPlayedItems = false, initialShowFutureItems = false)
        store.put("feed", model)
        model.stateLiveData.observe(owner) { }
        tick()
    }

    private fun select(filters: String) {
        selection = StreamFilterSelection.parse(filters)
        model.updateVisibility(selection)
        tick()
    }

    private fun displayed(): Set<Long> {
        val categories = setOf(StreamListFilter.VIDEOS, StreamListFilter.LIVE, StreamListFilter.SHORTS) +
            if (model.getShowFutureItemsFromPreferences()) setOf(StreamListFilter.UPCOMING) else emptySet()
        val filter = FeedItemFilter(selection, categories, model.getShowPlayedItemsFromPreferences(), model.getShowPartiallyPlayedItemsFromPreferences(), false, null)
        val blocking = ContentBlockingHelper.getRules(context, ContentBlockingHelper.Target.SUBSCRIPTIONS)
        return state().items.filter { filter.matches(it.streamWithState, blocking) }.map { it.streamWithState.stream.uid }.toSet()
    }

    private fun setDefaults(played: Boolean, partial: Boolean, upcoming: Boolean) {
        preferences.edit()
            .putBoolean(context.getString(R.string.feed_show_watched_items_key), played)
            .putBoolean(context.getString(R.string.feed_show_partially_watched_items_key), partial)
            .putBoolean(context.getString(R.string.feed_show_future_items_key), upcoming).commit()
    }

    private fun state() = model.stateLiveData.value as FeedState.LoadedState

    private fun tick() = clock.advanceTimeBy(1, TimeUnit.SECONDS)

    private fun stream(id: Long, upcoming: Boolean? = false, date: OffsetDateTime? = now.minusDays(1)) = StreamEntity(
        uid = id, serviceId = 0, url = "https://example.com/video/$id", title = "Video $id", streamType = StreamType.VIDEO_STREAM,
        duration = 100, uploader = "Channel", uploadDate = date, upcomingStatus = upcoming
    )

    private fun seed(vararg streams: StreamEntity) {
        database.runInTransaction {
            database.streamDAO().insertAll(streams.toList())
            database.feedDAO().insertAll(streams.map { FeedEntity(it.uid, subscription) })
        }
    }

    private class TestOwner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }
}
