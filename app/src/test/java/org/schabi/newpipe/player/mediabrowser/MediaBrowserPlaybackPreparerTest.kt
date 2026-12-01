/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediabrowser

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.preference.PreferenceManager
import androidx.room.Room
import io.reactivex.rxjava3.android.plugins.RxAndroidPlugins
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.subjects.SingleSubject
import java.time.OffsetDateTime
import java.util.function.BiConsumer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.MockedStatic
import org.mockito.Mockito.mockStatic
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.playlist.model.PlaylistEntity
import org.schabi.newpipe.database.playlist.model.PlaylistStreamEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.search.filter.FilterItem
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.PlaybackPresentationMode
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.PlayerService
import org.schabi.newpipe.player.PlayerType
import org.schabi.newpipe.player.playqueue.ChannelTabPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ExtractorHelper
import org.schabi.newpipe.util.SerializedCache
import org.schabi.newpipe.util.ServiceHelper

/** Real persisted media, queue serialization and service intents; only remote extraction is fake. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MediaBrowserPlaybackPreparerTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null
    private lateinit var database: AppDatabase
    private lateinit var extractor: MockedStatic<ExtractorHelper>
    private lateinit var preparer: MediaBrowserPlaybackPreparer
    private lateinit var profile: String
    private val errors = mutableListOf<Pair<CharSequence, Int>>()
    private var clearedErrors = 0
    private var onClear: (() -> Unit)? = null
    private val local = PlayQueueItem.localMedia(
        "Local audio", "content://media/audio/42", 300, "Artist", "Album", "Folder", "audio/mpeg", 42, false, "content://media/art/42"
    )
    private val radio = PlayQueueItem.radioStation("Station", "https://radio.example/live", "Jazz", true, "https://radio.example/logo.png")
    private val television = PlayQueueItem.liveTv("Channel", "https://tv.example/live.m3u8", "News", "application/x-mpegURL", "https://tv.example/logo.png")

    @Before
    fun setUp() {
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        profile = ProfileManager.getActiveProfileId(context)
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        RxAndroidPlugins.setMainThreadSchedulerHandler { Schedulers.trampoline() }
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
        extractor = mockStatic(ExtractorHelper::class.java)
        preparer = MediaBrowserPlaybackPreparer(
            context,
            BiConsumer { message, code -> errors += message to code },
            Runnable {
                clearedErrors++
                onClear?.invoke()
            }
        )
    }

    @After
    fun tearDown() {
        if (::preparer.isInitialized) preparer.dispose()
        if (::extractor.isInitialized) extractor.close()
        databaseField.set(null, previousDatabase)
        if (::database.isInitialized) database.close()
        SerializedCache.getInstance().clear()
        RxJavaPlugins.reset()
        RxAndroidPlugins.reset()
    }

    @Test
    fun historyRetainsDirectSourcesAndOneSelectedItemDespiteRepeatedVisits() {
        val remote = PlayQueueItem(info("https://video.example/saved"))
        val cases = listOf(
            local to StreamEntity(local),
            radio to StreamEntity(radio).copy(
                title = "Recorded song",
                uploader = radio.title,
                localAlbum = radio.uploader,
                url = radio.url + "#song-identity",
                thumbnailUrl = radio.localThumbnailUrl
            ),
            television to StreamEntity(television),
            remote to StreamEntity(remote)
        )
        for ((expected, entity) in cases) {
            val id = history(entity)
            database.streamHistoryDAO().insert(StreamHistoryEntity(id, OffsetDateTime.now().minusDays(1), 1, profile))
            preparer.prepareFromMediaItem(historyItem(id))
            val (intent, queue) = started()
            assertCarIntent(intent, false)
            assertEquals(1, queue.size())
            val actual = queue.item!!
            assertEquals(expected.sourceType, actual.sourceType)
            assertEquals(expected.serviceId, actual.serviceId)
            assertEquals(expected.url, actual.url)
            assertEquals(expected.title, actual.title)
            assertEquals(expected.mimeType, actual.mimeType)
            assertEquals(expected.localThumbnailUrl, actual.localThumbnailUrl)
            if (expected.isLocalMedia) {
                assertEquals(expected.album, actual.album)
                assertEquals(expected.folder, actual.folder)
                assertEquals(expected.localMediaId, actual.localMediaId)
            }
        }
        assertTrue(errors.isEmpty())
        extractor.verifyNoInteractions()
    }

    @Test
    fun localPlaylistPreservesMixedSourcesDuplicateOccurrencesAndSelectedIndex() {
        val remote = PlayQueueItem(info("https://video.example/playlist"))
        val items = listOf(local, remote, television, local)
        val ids = listOf(local, remote, television).map { database.streamDAO().insert(StreamEntity(it)) }
        val playlist = database.playlistDAO().insert(PlaylistEntity(name = "Mixed", isThumbnailPermanent = false, thumbnailStreamId = ids[0], displayIndex = 0, profileId = profile))
        database.playlistStreamDAO().insertAllForProfile(profile, playlist, listOf(ids[0], ids[1], ids[2], ids[0]).mapIndexed { index, id -> PlaylistStreamEntity(playlist, id, index) })

        preparer.setPlayWhenReady(true)
        preparer.prepareFromMediaItem(item(ID_BOOKMARKS, ID_LOCAL, playlist.toString(), "2"))
        val (intent, queue) = started()
        assertCarIntent(intent, true)
        assertEquals(items.map { it.sourceType }, queue.streams.map { it.sourceType })
        assertEquals(items.map { it.url }, queue.streams.map { it.url })
        assertEquals(2, queue.index)
        assertEquals(television.mimeType, queue.item!!.mimeType)
        assertTrue(errors.isEmpty())
        extractor.verifyNoInteractions()
    }

    @Test
    fun channelPlaybackStartsItsLazyQueueBeforeTheFirstPageHasLoaded() {
        val url = "https://video.example/channel"
        val tab = ListLinkHandler(url, "$url/videos", "channel", listOf(FilterItem(-1, ChannelTabs.VIDEOS)), emptyList())
        val channel = ChannelInfo(0, "channel", url, url, "Channel", tab).apply { tabs = listOf(tab) }
        extractor.`when`<Single<ChannelInfo>> { ExtractorHelper.getChannelInfo(0, url, false) }.thenReturn(Single.just(channel))

        preparer.prepareFromMediaItem(
            MediaItem.Builder().setMediaId(
                Uri.parse(ID_ROOT).buildUpon().appendPath(ID_INFO_ITEM).appendPath(ID_CHANNEL).appendPath("0").appendQueryParameter(ID_URL, url).build().toString()
            ).build()
        )

        val (intent, queue) = started()
        assertCarIntent(intent, false)
        assertTrue(queue is ChannelTabPlayQueue)
        assertTrue(queue.isEmpty)
        assertFalse(queue.isComplete)
        assertTrue(errors.isEmpty())
        extractor.verify { ExtractorHelper.getChannelInfo(0, url, false) }
        extractor.verifyNoMoreInteractions()
    }

    @Test
    fun emptySavedPlaylistReportsUnavailableInsteadOfLaunchingAnEmptyCompleteQueue() {
        val playlist = database.playlistDAO().insert(PlaylistEntity(name = "Empty", isThumbnailPermanent = false, thumbnailStreamId = -1, displayIndex = 0, profileId = profile))

        preparer.prepareFromMediaItem(item(ID_BOOKMARKS, ID_LOCAL, playlist.toString(), "0"))

        assertNull(shadowOf(context).nextStartedService)
        assertEquals(1, errors.size)
        assertEquals(0, clearedErrors)
        extractor.verifyNoInteractions()
    }

    @Test
    fun historyFromAnotherProfileCannotStartUntilThatProfileIsSelected() {
        val owner = otherProfile()
        val id = history(StreamEntity(local), owner)
        preparer.prepareFromMediaItem(historyItem(id))
        assertNull(shadowOf(context).nextStartedService)
        assertEquals(1, errors.size)
        switchProfile(owner)
        preparer.prepareFromMediaItem(historyItem(id))
        assertEquals(local.sourceType, started().second.item!!.sourceType)
    }

    @Test
    fun latestRequestOwnsPlaybackAndPauseDuringLoadingDoesNotDisableResume() {
        val oldUrl = "https://video.example/old"
        val nextUrl = "https://video.example/next"
        val old = remote(oldUrl)
        val next = remote(nextUrl)
        preparer.setPlayWhenReady(true)
        preparer.prepareFromMediaItem(streamItem(oldUrl))
        assertTrue(old.hasObservers())
        preparer.prepareFromMediaItem(streamItem(nextUrl))
        assertFalse(old.hasObservers())
        old.onSuccess(info(oldUrl))
        assertNull(shadowOf(context).nextStartedService)
        preparer.setPlayWhenReady(false)
        next.onSuccess(info(nextUrl))
        val (intent, queue) = started()
        assertCarIntent(intent, false)
        assertEquals(nextUrl, queue.item!!.url)
        assertEquals(1, clearedErrors)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun profileSwitchCancelsExtractionEvenWhenTheOriginalProfileReturns() {
        val owner = otherProfile()
        val url = "https://video.example/old-profile"
        val delayed = remote(url)
        preparer.prepareFromMediaItem(streamItem(url))
        assertTrue(delayed.hasObservers())
        switchProfile(owner)
        assertFalse(delayed.hasObservers())
        switchProfile(profile)
        delayed.onSuccess(info(url))
        assertNull(shadowOf(context).nextStartedService)
        assertEquals(0, clearedErrors)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun voiceSearchUsesTheSameProfileCancellationAsMediaIds() {
        val owner = otherProfile()
        ServiceHelper.setSelectedServiceId(context, 0)
        val search = SingleSubject.create<SearchInfo>()
        extractor.`when`<Single<SearchInfo>> { ExtractorHelper.searchFor(0, "query", emptyList(), "") }.thenReturn(search)
        preparer.prepareFromMediaItem(MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery("query").build()).build())
        assertTrue(search.hasObservers())
        switchProfile(owner)
        assertFalse(search.hasObservers())
        search.onSuccess(
            SearchInfo(0, SearchQueryHandler("https://video.example/search", "https://video.example/search", "query", emptyList(), emptyList()), "query").apply {
                relatedItems = listOf(StreamInfoItem(0, "https://video.example/result", "Result", StreamType.VIDEO_STREAM))
            }
        )
        assertNull(shadowOf(context).nextStartedService)
        extractor.verify { ExtractorHelper.searchFor(0, "query", emptyList(), "") }
        extractor.verifyNoMoreInteractions()
    }

    @Test
    fun unsupportedRequestCancelsThePreviousLoad() {
        val url = "https://video.example/cancelled"
        val delayed = remote(url)
        preparer.prepareFromMediaItem(streamItem(url))
        preparer.prepareFromMediaItem(MediaItem.EMPTY)
        assertFalse(delayed.hasObservers())
        delayed.onSuccess(info(url))
        assertNull(shadowOf(context).nextStartedService)
        assertEquals(1, errors.size)
        assertEquals(0, clearedErrors)
    }

    @Test
    fun disposeCancelsPreparationAndRejectsFurtherRequests() {
        val url = "https://video.example/disposed"
        val delayed = remote(url)
        preparer.prepareFromMediaItem(streamItem(url))
        preparer.dispose()
        assertFalse(delayed.hasObservers())
        preparer.prepareFromMediaItem(streamItem("https://video.example/after-dispose"))
        delayed.onSuccess(info(url))
        assertNull(shadowOf(context).nextStartedService)
        extractor.verify { ExtractorHelper.getStreamInfo(0, url, false) }
        extractor.verifyNoMoreInteractions()
        assertTrue(errors.isEmpty())
    }

    @Test
    fun profileChangeFromTheSuccessCallbackCannotLaunchTheRetiredQueue() {
        val url = "https://video.example/immediate"
        val owner = otherProfile()
        extractor.`when`<Single<StreamInfo>> { ExtractorHelper.getStreamInfo(0, url, false) }.thenReturn(Single.just(info(url)))
        onClear = { switchProfile(owner) }
        preparer.prepareFromMediaItem(streamItem(url))
        assertEquals(1, clearedErrors)
        assertNull(shadowOf(context).nextStartedService)
    }

    @Test
    fun immediateSuccessCannotReplaceTheSubscriptionStartedByItsCallback() {
        val firstUrl = "https://video.example/immediate-first"
        val nextUrl = "https://video.example/reentrant-next"
        extractor.`when`<Single<StreamInfo>> { ExtractorHelper.getStreamInfo(0, firstUrl, false) }.thenReturn(Single.just(info(firstUrl)))
        val next = remote(nextUrl)
        onClear = {
            onClear = null
            preparer.prepareFromMediaItem(streamItem(nextUrl))
        }
        preparer.prepareFromMediaItem(streamItem(firstUrl))
        assertTrue(next.hasObservers())
        assertNull(shadowOf(context).nextStartedService)
        next.onSuccess(info(nextUrl))
        assertEquals(nextUrl, started().second.item!!.url)
        assertEquals(2, clearedErrors)
    }

    private fun history(entity: StreamEntity, owner: String = profile): Long {
        val id = database.streamDAO().insert(entity)
        database.streamHistoryDAO().insert(StreamHistoryEntity(id, OffsetDateTime.now(), 1, owner))
        return id
    }

    private fun otherProfile(): String {
        val active = ProfileManager.getActiveProfileId(context)
        val created = ProfileManager.createProfile(context, "Other")!!.id
        switchProfile(active)
        return created
    }

    private fun switchProfile(id: String) {
        assertTrue(ProfileManager.setActiveProfile(context, id))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun remote(url: String): SingleSubject<StreamInfo> = SingleSubject.create<StreamInfo>().also {
        extractor.`when`<Single<StreamInfo>> { ExtractorHelper.getStreamInfo(0, url, false) }.thenReturn(it)
    }

    private fun info(url: String): StreamInfo = StreamInfo(0, url.substringAfterLast('/'), url, "Video").apply {
        streamType = StreamType.VIDEO_STREAM
        duration = 300
    }

    private fun item(vararg paths: String): MediaItem = MediaItem.Builder().setMediaId(
        Uri.parse(ID_ROOT).buildUpon().apply { paths.forEach(::appendPath) }.build().toString()
    ).build()

    private fun historyItem(id: Long) = item(ID_HISTORY, id.toString())

    private fun streamItem(url: String): MediaItem = MediaItem.Builder().setMediaId(
        Uri.parse(ID_ROOT).buildUpon().appendPath(ID_INFO_ITEM).appendPath(ID_STREAM).appendPath("0").appendQueryParameter(ID_URL, url).build().toString()
    ).build()

    private fun started(): Pair<Intent, PlayQueue> {
        val intent = requireNotNull(shadowOf(context).nextStartedService)
        val queue = requireNotNull(SerializedCache.getInstance().take(intent.getStringExtra(Player.PLAY_QUEUE_KEY)!!, PlayQueue::class.java))
        return intent to queue
    }

    private fun assertCarIntent(intent: Intent, playing: Boolean) {
        assertEquals(PlayerService::class.java.name, intent.component!!.className)
        assertEquals(PlayerType.AUDIO, intent.getSerializableExtra(Player.PLAYER_TYPE))
        assertEquals(PlaybackPresentationMode.CAR_AUDIO, intent.getSerializableExtra(Player.PLAYBACK_PRESENTATION_MODE))
        assertEquals(playing, intent.getBooleanExtra(Player.PLAY_WHEN_READY, !playing))
        assertTrue(intent.getBooleanExtra(Player.RESUME_PLAYBACK, false))
        assertTrue(intent.getBooleanExtra(PlayerService.SHOULD_START_FOREGROUND_EXTRA, false))
    }
}
