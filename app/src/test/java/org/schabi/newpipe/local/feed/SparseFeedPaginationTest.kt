/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.Observer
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.spy
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.FeedEntity
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.databinding.FragmentFeedBinding
import org.schabi.newpipe.error.ErrorPanelHelper
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.fragments.BaseStateFragment
import org.schabi.newpipe.local.feed.item.StreamItem
import org.schabi.newpipe.local.feed.service.FeedEventManager
import org.schabi.newpipe.local.search.ContextualSearchHelper
import org.schabi.newpipe.local.subscription.FeedGroupIcon
import org.schabi.newpipe.util.ContentBlockingHelper
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.StreamFilterSelection
import org.schabi.newpipe.util.StreamListFilter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SparseFeedPaginationTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val clock = TestScheduler()
    private val store = ViewModelStore()
    private val scope = FeedScope(0, SubscriptionEntity.YOUTUBE_MODE_REGULAR)
    private val musicScope = FeedScope(0, SubscriptionEntity.YOUTUBE_MODE_MUSIC)
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null
    private lateinit var database: AppDatabase
    private lateinit var owner: TestOwner
    private var subscription = 0L

    @Before
    fun setUp() {
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        RxJavaPlugins.setComputationSchedulerHandler { clock }
        RxAndroidPlugins.setMainThreadSchedulerHandler { Schedulers.trampoline() }
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        ServiceHelper.setSelectedServiceId(context, 0)
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
        subscription = database.subscriptionDAO().insert(
            SubscriptionEntity(serviceId = 0, url = CHANNEL_URL, name = "Channel")
        )
        owner = TestOwner().apply { lifecycle.currentState = Lifecycle.State.STARTED }
        FeedEventManager.reset(scope)
        FeedEventManager.reset(musicScope)
    }

    @After
    fun tearDown() {
        owner.lifecycle.currentState = Lifecycle.State.DESTROYED
        store.clear()
        FeedEventManager.reset(scope)
        FeedEventManager.reset(musicScope)
        databaseField.set(null, previousDatabase)
        database.close()
        RxJavaPlugins.reset()
        RxAndroidPlugins.reset()
    }

    @Test
    fun firstMatchAtRow501LoadsWithoutScrollingAndStopsWhenTheViewportIsFilled() {
        seed(900, liveIds = (501L..508L).toSet())
        val model = model()
        val initial = state(model)
        assertEquals(500, initial.items.size)
        assertTrue(visible(initial).isEmpty())

        assertEquals((501L..508L).toList(), fillViewport(model))
        assertEquals(750, state(model).items.size)
        assertFalse(model.hasNewerCachedPage())
    }

    @Test
    fun emptyFragmentRenderContinuesWhenResumedEvenBeforeTheRecyclerViewCanBeLaidOut() {
        seed(600, liveIds = setOf(501))
        val model = model()
        val snapshot = state(model)
        val binding = FragmentFeedBinding.inflate(LayoutInflater.from(ContextThemeWrapper(context, R.style.LightTheme)))
        val adapter = GroupieAdapter()
        binding.itemsList.adapter = adapter
        val fragment = spy(FeedFragment())
        doReturn(binding.root.context).`when`(fragment).context
        doReturn(false).`when`(fragment).isResumed
        mapOf(
            "_feedBinding" to binding,
            "viewModel" to model,
            "groupAdapter" to adapter,
            "quickFilters" to FeedQuickFilterState(PreferenceManager.getDefaultSharedPreferences(context), SubscriptionEntity.DEFAULT_PROFILE_ID, -1)
        ).forEach { (name, value) ->
            FeedFragment::class.java.getDeclaredField(name).apply { isAccessible = true }.set(fragment, value)
        }
        BaseStateFragment::class.java.getDeclaredField("errorPanelHelper").apply { isAccessible = true }
            .set(fragment, mock(ErrorPanelHelper::class.java))
        val render = FeedFragment::class.java.getDeclaredMethod(
            "applyFilteredFeedItems",
            FeedState.LoadedState::class.java,
            Boolean::class.javaPrimitiveType,
            List::class.java
        ).apply { isAccessible = true }

        assertEquals(View.GONE, binding.itemsList.visibility)
        assertFalse(binding.itemsList.isLaidOut)
        assertTrue(visible(snapshot).isEmpty())
        // Real Groupie empty-to-empty completion must respect the paused neighboring tab.
        render.invoke(fragment, snapshot, false, emptyList<StreamItem>())
        tick()
        assertEquals(500, state(model).items.size)

        doReturn(true).`when`(fragment).isResumed
        render.invoke(fragment, snapshot, false, emptyList<StreamItem>())
        tick()
        assertEquals(600, state(model).items.size)
        assertEquals(listOf(501L), visible(state(model)))
        assertEquals(0, adapter.itemCount)
        assertFalse(binding.itemsList.isLaidOut)
        binding.itemsList.adapter = null
    }

    @Test
    fun aFewVisibleRowsKeepExpandingUntilLaterMatchesOrTheEndOfTheCache() {
        seed(900, liveIds = setOf(1, 501, 751))
        val model = model()
        assertEquals(listOf(1L), visible(state(model)))

        assertEquals(listOf(1L, 501L, 751L), fillViewport(model))
        assertEquals(900, state(model).items.size)
        assertFalse(model.hasOlderCachedPage())
        assertFalse(model.continueSparseResults(state(model), visibleCount = 3, canScroll = false))
    }

    @Test
    fun contextualSearchCrossesAnEmpty3000RowWindowAndChangingTheQueryStartsFromTheBeginning() {
        seed(3_600, matchingTitleIds = setOf(3_501, 3_502))
        val model = model()
        assertTrue(visible(state(model), selection = "", query = "Needle").isEmpty())

        assertEquals(listOf(3_501L, 3_502L), fillViewport(model, selection = "", query = "Needle"))
        assertTrue(model.hasNewerCachedPage())
        assertEquals(600, state(model).items.size)

        // An explicit return to an empty newer page must not bounce back to the matches.
        assertTrue(model.showNewerCachedPage())
        tick()
        assertTrue(fillViewport(model, selection = "", query = "Needle").isEmpty())
        assertFalse(model.hasNewerCachedPage())
        assertTrue(model.hasOlderCachedPage())
        assertTrue(model.showOlderCachedPage())
        tick()
        assertEquals(listOf(3_501L, 3_502L), fillViewport(model, selection = "", query = "Needle"))

        val previousQuery = state(model)
        assertTrue(model.restartCachedPagination())
        assertFalse(model.continueSparseResults(previousQuery, visibleCount = 2, canScroll = false))
        tick()
        assertEquals((1L..500L).toList(), fillViewport(model, selection = "", query = ""))
        assertFalse(model.hasNewerCachedPage())
    }

    @Test
    fun sparseMatchesStayVisibleAtTheWindowBoundaryAndOlderPagesRemainReachable() {
        seed(3_600, liveIds = setOf(1, 3_501))
        val model = model()

        assertEquals(listOf(1L), fillViewport(model))
        assertEquals(3_000, state(model).items.size)
        assertFalse(model.hasNewerCachedPage())
        assertTrue(model.hasOlderCachedPage())
        assertTrue(model.showOlderCachedPage())
        tick()
        assertEquals(listOf(3_501L), fillViewport(model))
        assertTrue(model.hasNewerCachedPage())
        assertFalse(model.hasOlderCachedPage())
    }

    @Test
    fun entirelyBlockedCacheStopsAfterItsLastWindowWithoutExposingBlockedRows() {
        seed(3_301)
        ContentBlockingHelper.blockChannel(context, CHANNEL_URL, "Channel")
        val model = model()

        assertTrue(fillViewport(model, selection = "").isEmpty())
        assertEquals(301, state(model).items.size)
        assertTrue(model.hasNewerCachedPage())
        assertFalse(model.hasOlderCachedPage())
        repeat(3) {
            assertFalse(model.continueSparseResults(state(model), visibleCount = 0, canScroll = false))
            tick()
            assertEquals(301, state(model).items.size)
        }
    }

    @Test
    fun staleAndInactiveSnapshotsCannotAdvanceAndNewScopesStartFromTheirFirstPage() {
        seed(3_600, liveIds = setOf(3_501))
        seedMusic()
        val emptyGroup = database.feedGroupDAO().insert(FeedGroupEntity(0, "Empty", FeedGroupIcon.ALL))
        val model = model()
        val initial = state(model)
        assertTrue(model.continueSparseResults(initial, visibleCount = 0, canScroll = false))
        assertFalse(model.continueSparseResults(initial, visibleCount = 0, canScroll = false))
        tick()
        val beforePause = state(model)

        owner.lifecycle.currentState = Lifecycle.State.CREATED
        assertFalse(model.continueSparseResults(beforePause, visibleCount = 0, canScroll = false))
        owner.lifecycle.currentState = Lifecycle.State.STARTED
        tick()
        assertFalse(model.continueSparseResults(beforePause, visibleCount = 0, canScroll = false))
        assertEquals(listOf(3_501L), fillViewport(model))
        val previousScope = state(model)
        assertTrue(model.hasNewerCachedPage())

        ServiceHelper.setYoutubeMusicMode(context)
        assertFalse(model.continueSparseResults(previousScope, visibleCount = 1, canScroll = false))
        tick()
        assertEquals(listOf(100_001L), fillViewport(model))
        assertFalse(model.hasNewerCachedPage())

        val previousGroup = state(model)
        model.selectGroup(emptyGroup)
        assertFalse(model.continueSparseResults(previousGroup, visibleCount = 1, canScroll = false))
        tick()
        assertTrue(fillViewport(model).isEmpty())
    }

    private fun model() = FeedViewModel(context, initialShowPlayedItems = true, initialShowPartiallyPlayedItems = true, initialShowFutureItems = true).also {
        store.put("feed", it)
        it.stateLiveData.observe(owner, Observer { })
        tick()
    }

    /** Real Room snapshots and production filters; layout feedback represents a six-row viewport. */
    private fun fillViewport(model: FeedViewModel, selection: String = "LIVE", query: String = ""): List<Long> {
        repeat(40) {
            val snapshot = state(model)
            assertTrue("Raw snapshots must stay bounded", snapshot.items.size <= 3_000)
            val visible = visible(snapshot, selection, query)
            if (!model.continueSparseResults(snapshot, visible.size, canScroll = visible.size > 6)) return visible
            tick()
        }
        error("Pagination did not stop at a scrollable viewport or the end of the cache")
    }

    private fun visible(state: FeedState.LoadedState, selection: String = "LIVE", query: String = ""): List<Long> {
        val rules = ContentBlockingHelper.getRules(context, ContentBlockingHelper.Target.SUBSCRIPTIONS)
        val filter = FeedItemFilter(
            StreamFilterSelection.parse(selection),
            setOf(StreamListFilter.VIDEOS, StreamListFilter.LIVE, StreamListFilter.SHORTS, StreamListFilter.UPCOMING),
            showWatched = true,
            showPartiallyWatched = true,
            hideMembersOnly = false,
            thresholdTime = null
        )
        val filtered = state.items.filter { filter.matches(it.streamWithState, rules) }
        return ContextualSearchHelper.filter(filtered, query) {
            arrayOf(it.streamWithState.stream.title, it.streamWithState.stream.uploader)
        }.map { it.streamWithState.stream.uid }
    }

    private fun state(model: FeedViewModel) = model.stateLiveData.value as FeedState.LoadedState

    private fun tick() {
        clock.advanceTimeBy(1, TimeUnit.SECONDS)
    }

    private fun seed(count: Int, liveIds: Set<Long> = emptySet(), matchingTitleIds: Set<Long> = emptySet()) {
        val published = OffsetDateTime.now()
        val streams = (1L..count.toLong()).map { id ->
            StreamEntity(
                uid = id,
                serviceId = 0,
                url = "https://example.com/video/$id",
                title = if (id in matchingTitleIds) "Needle $id" else "Video $id",
                streamType = if (id in liveIds) StreamType.LIVE_STREAM else StreamType.VIDEO_STREAM,
                duration = 600,
                uploader = "Channel",
                uploaderUrl = CHANNEL_URL,
                uploadDate = published.minusSeconds(id)
            )
        }
        database.runInTransaction {
            database.streamDAO().insertAll(streams)
            database.feedDAO().insertAll(streams.map { FeedEntity(it.uid, subscription) })
        }
    }

    private fun seedMusic() {
        val channel = database.subscriptionDAO().insert(
            SubscriptionEntity(serviceId = 0, url = "https://example.com/music", name = "Music", youtubeModeMask = SubscriptionEntity.YOUTUBE_MODE_MUSIC)
        )
        database.runInTransaction {
            database.streamDAO().insert(
                StreamEntity(
                    uid = 100_001,
                    serviceId = 0,
                    url = "https://example.com/music/live",
                    title = "Music live",
                    streamType = StreamType.LIVE_STREAM,
                    duration = 0,
                    uploader = "Music"
                )
            )
            database.feedDAO().insert(FeedEntity(100_001, channel, SubscriptionEntity.YOUTUBE_MODE_MUSIC))
        }
    }

    private class TestOwner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    companion object {
        private const val CHANNEL_URL = "https://example.com/channel/regular"
    }
}
