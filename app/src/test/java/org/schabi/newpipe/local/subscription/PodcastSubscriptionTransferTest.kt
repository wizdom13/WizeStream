/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.core.net.toUri
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import androidx.room.Room
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker.Result
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkerParameters
import androidx.work.impl.WorkManagerImpl
import androidx.work.workDataOf
import com.google.common.util.concurrent.Futures
import io.reactivex.rxjava3.core.Flowable
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.rss.RssFeedLoader
import org.schabi.newpipe.extractor.services.rss.RssFeedParser
import org.schabi.newpipe.extractor.services.rss.RssLinks
import org.schabi.newpipe.extractor.services.rss.RssOpml
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.feed.FeedDatabaseManager
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.local.subscription.workers.ImportExportJsonHelper
import org.schabi.newpipe.local.subscription.workers.SubscriptionExportWorker
import org.schabi.newpipe.local.subscription.workers.SubscriptionImportInput
import org.schabi.newpipe.local.subscription.workers.SubscriptionImportWorker
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ServiceHelper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@SuppressLint("RestrictedApi") // Inspect the scheduled destination without starting WorkManager's scheduler.
class PodcastSubscriptionTransferTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var database: AppDatabase
    private var previousDatabase: Any? = null
    private lateinit var profileId: String
    private lateinit var workManager: WorkManagerImpl
    private var previousWorkManager: WorkManagerImpl? = null

    @Before
    fun setUp() {
        profileId = ProfileManager.getActiveProfileId(context)
        previousWorkManager = WorkManagerImpl.getInstance()
        workManager = mock(WorkManagerImpl::class.java)
        WorkManagerImpl.setDelegate(workManager)
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
    }

    @After
    fun tearDown() {
        executor.shutdownNow()
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS))
        databaseField.set(null, previousDatabase)
        database.close()
        WorkManagerImpl.setDelegate(previousWorkManager)
    }

    @Test
    fun opmlImportKeepsTheCapturedProfileAndExistingSubscriptionSettings() {
        val firstUrl = RssLinks.channelUrl("https://shows.example/one.xml")
        val original = SubscriptionEntity(
            serviceId = ServiceList.Podcasts.serviceId,
            url = firstUrl,
            name = "Local title",
            notificationMode = 1,
            notificationKeywords = "keep",
            feedMuted = true
        )
        val manager = SubscriptionManager(context, profileId)
        manager.insertSubscription(original)
        val input = opmlFile(
            """<opml version="2.0"><body><outline text="Podcasts">
            <outline type="rss" text="Imported title" xmlUrl="https://shows.example/one.xml"/>
            <outline type="rss" text="Second" xmlUrl="https://shows.example/two.xml"/>
            </outline></body></opml>"""
        )
        val request = SubscriptionImportScheduling.request(input, profileId)
        assertEquals(NetworkType.NOT_REQUIRED, request.workSpec.constraints.requiredNetworkType)
        val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
        assertTrue(ProfileManager.setActiveProfile(context, other.id))

        val result = run(SubscriptionImportWorker(context, parameters(request.workSpec.input)))

        assertTrue(result is Result.Success)
        val stored = manager.subscriptions().blockingFirst()
        assertEquals(2, stored.size)
        val preserved = stored.single { it.url == firstUrl }
        assertEquals(original.uid, preserved.uid)
        assertEquals("Local title", preserved.name)
        assertEquals(1, preserved.notificationMode)
        assertEquals("keep", preserved.notificationKeywords)
        assertTrue(preserved.feedMuted)
        assertTrue(SubscriptionManager(context, other.id).subscriptions().blockingFirst().isEmpty())
    }

    @Test
    fun opmlImportKeepsServiceIdentityAndMixedGroupsFollowFeedScopeUnlessAllPlatformsIsEnabled() {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val serviceKey = context.getString(R.string.current_service_key)
        val previousService = preferences.getString(serviceKey, null)
        val previousAll = if (preferences.contains(FeedScope.ALL_PLATFORMS_KEY)) preferences.getBoolean(FeedScope.ALL_PLATFORMS_KEY, false) else null
        preferences.edit().putBoolean(FeedScope.ALL_PLATFORMS_KEY, false).commit()
        ServiceHelper.setSelectedServiceId(context, ServiceList.YouTube.serviceId)
        val manager = SubscriptionManager(context, profileId)
        val youtube = SubscriptionEntity(serviceId = ServiceList.YouTube.serviceId, url = "https://www.youtube.com/channel/kept", name = "YouTube fixture", feedMuted = false)
        manager.insertSubscription(youtube)
        val feedUrl = "https://shows.example/mixed-library.xml"
        val input = opmlFile(
            """<opml version="2.0"><body><outline text="Imported podcast" xmlUrl="$feedUrl"/>
                <outline text="Duplicate podcast" xmlUrl="$feedUrl"/></body></opml>"""
        )
        val data = SubscriptionImportScheduling.request(input, profileId).workSpec.input
        assertTrue(run(SubscriptionImportWorker(context, parameters(data))) is Result.Success)
        assertTrue(run(SubscriptionImportWorker(context, parameters(data))) is Result.Success)
        val stored = manager.subscriptions().blockingFirst()
        assertEquals(2, stored.size)
        assertEquals(youtube.uid, stored.single { it.serviceId == ServiceList.YouTube.serviceId }.uid)
        val podcast = stored.single { it.serviceId == ServiceList.Podcasts.serviceId }
        assertEquals(RssLinks.channelUrl(feedUrl), podcast.url)
        val feed = RssFeedParser.parse(
            """<rss version="2.0"><channel><title>Podcast fixture</title>
                <item><guid>audio</guid><title>Audio episode</title><enclosure url="https://media.example/audio.mp3" type="audio/mpeg"/></item>
                <item><guid>video</guid><title>Video episode</title><enclosure url="https://media.example/video.mp4" type="video/mp4"/></item>
                </channel></rss>""".byteInputStream(),
            feedUrl
        )
        val feedManager = FeedDatabaseManager(context, profileId)
        val youtubeUpload = StreamInfoItem(0, "https://www.youtube.com/watch?v=fixture", "YouTube upload", StreamType.VIDEO_STREAM).apply {
            uploaderName = youtube.name
            uploaderUrl = youtube.url
            viewCount = 9_999
        }
        feedManager.upsertAll(youtube.uid, listOf(youtubeUpload))
        feedManager.upsertAll(podcast.uid, RssFeedLoader.items(ServiceList.Podcasts.serviceId, feed))
        val groupId = database.feedGroupDAO().insert(FeedGroupEntity(0, "Mixed group", FeedGroupIcon.PODCASTS, profileId = profileId))
        database.feedGroupDAO().updateSubscriptionsForGroupForProfile(profileId, groupId, listOf(youtube.uid, podcast.uid))
        val observer = FeedScope.feedChanges(context).switchMap { scope ->
            Flowable.combineLatest(
                feedManager.observeStreams(FeedGroupEntity.GROUP_ALL_ID, true, true, true, scope),
                feedManager.observeStreams(groupId, true, true, true, scope)
            ) { all, group -> all.map { it.stream.title }.toSet() to group.map { it.stream.title }.toSet() }
        }.test()
        try {
            val video = setOf("YouTube upload")
            val episodes = setOf("Audio episode", "Video episode")
            observer.awaitCount(1).assertValueAt(0, video to video)
            ServiceHelper.setSelectedServiceId(context, ServiceList.Podcasts.serviceId)
            shadowOf(Looper.getMainLooper()).idle()
            observer.awaitCount(2).assertValueAt(1, episodes to episodes)
            for (group in listOf(FeedGroupEntity.GROUP_ALL_ID, groupId)) {
                val pages = (0..2).map { offset ->
                    feedManager.getStreams(group, true, true, true, FeedScope.forFeeds(context), limit = 1, offset = offset, sortByViews = true)
                        .timeout(5, TimeUnit.SECONDS).blockingGet().orEmpty()
                }
                // The foreign upload ranks first by views globally. Scope must be applied before
                // LIMIT/OFFSET, so neither podcast page can be displaced by that YouTube row.
                assertEquals(listOf(1, 1, 0), pages.map { it.size })
                assertEquals(episodes, pages.flatten().map { it.stream.title }.toSet())
                assertTrue(pages.flatten().all { it.stream.serviceId == ServiceList.Podcasts.serviceId })
            }
            preferences.edit().putBoolean(FeedScope.ALL_PLATFORMS_KEY, true).commit()
            shadowOf(Looper.getMainLooper()).idle()
            observer.awaitCount(3).assertValueAt(2, (video + episodes) to (video + episodes))
            ServiceHelper.setSelectedServiceId(context, ServiceList.YouTube.serviceId)
            shadowOf(Looper.getMainLooper()).idle()
            observer.assertValueCount(3)
            preferences.edit().putBoolean(FeedScope.ALL_PLATFORMS_KEY, false).commit()
            shadowOf(Looper.getMainLooper()).idle()
            observer.awaitCount(4).assertValueAt(3, video to video).assertNoErrors()
            val storedGroupIds = database.feedGroupDAO().getSubscriptionIdsForProfile(profileId, groupId)
                .timeout(5, TimeUnit.SECONDS).blockingFirst().toSet()
            assertEquals(setOf(youtube.uid, podcast.uid), storedGroupIds)
            assertEquals(2, manager.subscriptions().blockingFirst().size)
        } finally {
            observer.cancel()
            val editor = preferences.edit().putString(serviceKey, previousService)
            if (previousAll == null) editor.remove(FeedScope.ALL_PLATFORMS_KEY) else editor.putBoolean(FeedScope.ALL_PLATFORMS_KEY, previousAll)
            editor.commit()
        }
    }

    @Test
    fun exportUnwrapsOnlyTheCapturedProfilesPodcastUrlsAndJsonStillIncludesEveryService() {
        val manager = SubscriptionManager(context, profileId)
        val feed = "https://shows.example/feed.xml?show=one&format=audio"
        val channel = RssLinks.channelUrl(feed)
        manager.insertSubscription(SubscriptionEntity(serviceId = ServiceList.Podcasts.serviceId, url = channel, name = "A & B"))
        manager.insertSubscription(SubscriptionEntity(serviceId = ServiceList.YouTube.serviceId, url = "https://www.youtube.com/channel/kept", name = "Video channel"))
        val other = requireNotNull(ProfileManager.createProfile(context, "Other export profile"))
        SubscriptionManager(context, other.id).insertSubscription(
            SubscriptionEntity(serviceId = ServiceList.Podcasts.serviceId, url = RssLinks.channelUrl("https://other.example/feed"), name = "Private to other profile")
        )
        assertTrue(ProfileManager.setActiveProfile(context, other.id))

        val opml = File(context.cacheDir, "podcasts-export.opml")
        assertTrue(run(exportWorker(opml, SubscriptionExportWorker.Format.OPML, profileId)) is Result.Success)
        val exported = opml.inputStream().use(RssOpml::read)
        assertEquals(listOf(feed), exported.map { it.feedUrl })
        assertEquals("A & B", exported.single().title)
        assertFalse(opml.readText().contains(RssLinks.BASE_URL))

        val json = File(context.cacheDir, "subscriptions-export.json")
        assertTrue(run(exportWorker(json, SubscriptionExportWorker.Format.JSON, profileId)) is Result.Success)
        val backup = json.inputStream().use(ImportExportJsonHelper::readFrom)
        assertEquals(setOf(ServiceList.Podcasts.serviceId, ServiceList.YouTube.serviceId), backup.map { it.serviceId }.toSet())
        assertEquals(channel, backup.single { it.serviceId == ServiceList.Podcasts.serviceId }.url)
    }

    @Test
    fun aDeletedDestinationCannotBeRecreatedByPendingImportOrSubscribeAndIsNotExported() {
        val deleted = requireNotNull(ProfileManager.createProfile(context, "Deleted import target"))
        val manager = SubscriptionManager(context, deleted.id)
        val input = opmlFile("""<opml version="2.0"><body><outline text="Show" xmlUrl="https://shows.example/feed"/></body></opml>""")
        val request = SubscriptionImportScheduling.request(input, deleted.id)
        assertTrue(ProfileManager.deleteProfile(context, deleted.id))

        assertTrue(run(SubscriptionImportWorker(context, parameters(request.workSpec.input))) is Result.Failure)
        val item = SubscriptionEntity(serviceId = ServiceList.Podcasts.serviceId, url = RssLinks.channelUrl("https://shows.example/feed"), name = "Stale")
        assertThrows(IllegalStateException::class.java) { manager.insertImportedSubscriptions(listOf(item)) }
        assertThrows(IllegalStateException::class.java) { manager.insertSubscriptionAndReturn(item) }
        assertTrue(database.subscriptionDAO().getAll().blockingFirst().isEmpty())

        val existingFile = File(context.cacheDir, "untouched.opml").apply { writeText("kept") }
        assertTrue(run(exportWorker(existingFile, SubscriptionExportWorker.Format.OPML, deleted.id)) is Result.Failure)
        assertEquals("kept", existingFile.readText())
    }

    @Test
    fun malformedOpmlReportsFailureWithoutImportingItsFirstOutline() {
        val input = opmlFile("""<opml version="2.0"><body><outline text="Show" xmlUrl="https://shows.example/feed"/>""")
        val request = SubscriptionImportScheduling.request(input, profileId)
        assertTrue(run(SubscriptionImportWorker(context, parameters(request.workSpec.input))) is Result.Failure)
        assertTrue(database.subscriptionDAO().getAllForProfile(profileId).blockingFirst().isEmpty())
    }

    @Test
    fun importFormatsUseSeparatePickersAndRetainPodcastDestinationAcrossRecreation() {
        org.schabi.newpipe.util.BridgeStateSaverInitializer.init(context)
        val host = Robolectric.buildActivity(PodcastUrlDialogTest.Host::class.java).setup().visible()
        try {
            val fragment = TransferFragment()
            host.get().supportFragmentManager.beginTransaction().add(fragment, "transfer").commitNow()
            fragment.helper.showImportFormats().listView.performItemClick(null, 0, 0)
            val json = requireNotNull(shadowOf(host.get()).nextStartedActivityForResult)
            assertEquals(SubscriptionFragment.JSON_MIME_TYPE, json.intent.type)
            host.get().activityResultRegistry.dispatchResult(json.requestCode, Activity.RESULT_CANCELED, null)

            fragment.helper.showImportFormats().listView.performItemClick(null, 1, 1)
            val opml = requireNotNull(shadowOf(host.get()).nextStartedActivityForResult)
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, opml.intent.action)
            assertEquals("*/*", opml.intent.type)
            val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
            assertTrue(ProfileManager.setActiveProfile(context, other.id))
            host.recreate()
            val uri = File(context.cacheDir, "AntennaPod.opml").toURI().toString().toUri()
            assertTrue(host.get().activityResultRegistry.dispatchResult(opml.requestCode, Activity.RESULT_OK, Intent().setData(uri)))
            val manager = host.get().supportFragmentManager
            manager.executePendingTransactions()
            val args = manager.fragments.filterIsInstance<ImportConfirmationDialog>().single().requireArguments()
            assertEquals(profileId, args.getString("profile_id"))
            assertEquals(
                SubscriptionImportInput.InputStreamMode(ServiceList.Podcasts.serviceId, uri.toString()),
                androidx.core.os.BundleCompat.getParcelable(args, "input", SubscriptionImportInput::class.java)
            )
        } finally {
            host.pause().stop().destroy()
        }
    }

    @Test
    fun exportPickerRecreationRetainsOpmlFormatAndItsOriginalProfile() {
        val host = Robolectric.buildActivity(PodcastUrlDialogTest.Host::class.java).setup().visible()
        try {
            val fragment = TransferFragment()
            host.get().supportFragmentManager.beginTransaction().add(fragment, "transfer").commitNow()
            fragment.helper.showExportFormats().listView.performItemClick(null, 1, 1)
            val launched = requireNotNull(shadowOf(host.get()).nextStartedActivityForResult)
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, launched.intent.action)
            assertEquals("text/x-opml", launched.intent.type)
            assertTrue(requireNotNull(launched.intent.getStringExtra(Intent.EXTRA_TITLE)).endsWith(".opml"))
            val other = requireNotNull(ProfileManager.createProfile(context, "Picker profile"))
            assertTrue(ProfileManager.setActiveProfile(context, other.id))
            host.recreate()

            val uri = File(context.cacheDir, "picked.opml").toURI().toString().toUri()
            assertTrue(host.get().activityResultRegistry.dispatchResult(launched.requestCode, Activity.RESULT_OK, Intent().setData(uri)))
            // Inspect the invocation without passing Java Mockito's null matchers to Kotlin APIs.
            val invocation = mockingDetails(workManager).invocations.single { it.method.name == "enqueueUniqueWork" }
            assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, invocation.arguments[1])
            val request = invocation.arguments[2] as OneTimeWorkRequest
            assertEquals(profileId, request.workSpec.input.getString("profileId"))
            assertEquals(SubscriptionExportWorker.Format.OPML.name, request.workSpec.input.getString("format"))
            assertEquals(uri.toString(), request.workSpec.input.getString("exportPath"))
        } finally {
            host.pause().stop().destroy()
        }
    }

    private fun opmlFile(xml: String): SubscriptionImportInput.InputStreamMode {
        val file = File(context.cacheDir, "import.opml").apply { writeText(xml) }
        return SubscriptionImportInput.InputStreamMode(ServiceList.Podcasts.serviceId, file.toURI().toString())
    }

    private fun exportWorker(file: File, format: SubscriptionExportWorker.Format, targetProfile: String) = SubscriptionExportWorker(
        context,
        parameters(workDataOf("exportPath" to file.toURI().toString(), "format" to format.name, "profileId" to targetProfile))
    )

    private fun parameters(data: androidx.work.Data): WorkerParameters = mock(WorkerParameters::class.java).apply {
        `when`(id).thenReturn(UUID.randomUUID())
        `when`(inputData).thenReturn(data)
        `when`(workerContext).thenReturn(Dispatchers.Unconfined)
        `when`(foregroundUpdater).thenReturn(ForegroundUpdater { _, _, _ -> Futures.immediateVoidFuture() })
    }

    private fun run(worker: CoroutineWorker): Result {
        val future = executor.submit<Result> { runBlocking { worker.doWork() } }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!future.isDone && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        return future.get(1, TimeUnit.SECONDS)
    }

    class TransferFragment : Fragment() {
        lateinit var helper: SubscriptionsImportExportHelper

        override fun onAttach(context: Context) {
            super.onAttach(context)
            helper = SubscriptionsImportExportHelper(this)
        }
    }
}
