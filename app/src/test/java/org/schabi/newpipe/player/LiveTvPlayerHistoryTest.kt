/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.app.Application
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.preference.PreferenceManager
import androidx.room.Room
import io.reactivex.rxjava3.core.Maybe
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.same
import org.mockito.MockedConstruction
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockConstruction
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.learning.LearningContentManager
import org.schabi.newpipe.local.history.HistoryRecordManager
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager

/** Keeps the real player history entry point, media tags, and adjacent preference-backed trackers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LiveTvPlayerHistoryTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val player = mock(Player::class.java)
    private val engine = mock(ExoPlayer::class.java)
    private val channel = tv("first")
    private var selectedQueue: PlayQueue? = LocalMediaPlayQueue(listOf(channel), 0)
    private var loaded: MediaItem? = null
    private var playing = false
    private var engineMissing = false
    private lateinit var controller: PlayerHistoryController
    private lateinit var writers: MockedConstruction<HistoryRecordManager>
    private val writerArguments = mutableListOf<List<Any?>>()
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private val learningField = LearningContentManager::class.java.getDeclaredField("instance").apply { isAccessible = true }
    private var previousDatabase: Any? = null
    private var previousLearning: Any? = null
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        preferences.edit().clear().putBoolean(context.getString(R.string.enable_watch_history_key), true).commit()
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        previousDatabase = databaseField.get(null)
        previousLearning = learningField.get(null)
        databaseField.set(null, database)
        learningField.set(null, null)
        `when`(player.context).thenReturn(context)
        `when`(player.prefs).thenReturn(preferences)
        `when`(player.playQueue).thenAnswer { selectedQueue }
        `when`(player.exoPlayer).thenReturn(engine)
        `when`(player.exoPlayerIsNull()).thenAnswer { engineMissing }
        `when`(player.isPlaying).thenAnswer { engine.isPlaying }
        `when`(engine.isPlaying).thenAnswer { playing }
        `when`(engine.playWhenReady).thenReturn(true)
        `when`(engine.currentMediaItem).thenAnswer { loaded }
        writers = mockConstruction(HistoryRecordManager::class.java) { writer, construction ->
            writerArguments += construction.arguments().toList()
            doReturn(Maybe.just(1L)).`when`(writer).onViewed(any(PlayQueueItem::class.java) ?: channel)
        }
        controller = PlayerHistoryController(player)
        controller.beginQueue(requireNotNull(selectedQueue))
    }

    @After
    fun tearDown() {
        try {
            if (::controller.isInitialized) controller.clear()
            learningField.get(null)?.let { learning ->
                val disposables = LearningContentManager::class.java.getDeclaredField("disposables").apply { isAccessible = true }
                (disposables.get(learning) as CompositeDisposable).dispose()
            }
        } finally {
            learningField.set(null, previousLearning)
            databaseField.set(null, previousDatabase)
            if (::writers.isInitialized) writers.close()
            if (::database.isInitialized) database.close()
            RxJavaPlugins.reset()
        }
    }

    @Test
    fun loadedTvWritesOnceOnlyAfterPlayingAndRetainsTheVisitThroughPauseAndBuffering() {
        // A selected queue and playWhenReady=true do not mean a loaded channel is playing.
        controller.onPlaybackEvents()
        loaded = LocalMediaItemTag.of(channel).asMediaItem()
        controller.onPlaybackEvents()
        assertWrites()

        playing = true
        controller.onPlaybackEvents()
        assertWrites(channel)
        assertEquals(ProfileManager.getActiveProfileId(context), writerArguments.single()[1])

        // Timeline/metadata refresh can wrap the same queue item in a new tag.
        loaded = LocalMediaItemTag.of(channel).withExtras("metadata refresh").asMediaItem()
        repeat(3) { controller.onPlaybackEvents() }
        playing = false
        controller.onPlaybackEvents()
        playing = true
        controller.onPlaybackEvents()
        engineMissing = true
        controller.onPlaybackEvents()
        engineMissing = false
        controller.onPlaybackEvents()
        assertWrites(channel)
    }

    @Test
    fun replacingTheQueueDoesNotRecordTheRetiringChannelOrAnUnloadedReplacement() {
        playing = true
        loaded = LocalMediaItemTag.of(channel).asMediaItem()
        controller.onPlaybackEvents()
        assertWrites(channel)

        val next = tv("next")
        selectedQueue = LocalMediaPlayQueue(listOf(next), 0)
        controller.beginQueue(requireNotNull(selectedQueue))
        controller.onPlaybackEvents() // The engine still exposes the retired queue's item.
        loaded = LocalMediaItemTag.of(tv("next")).asMediaItem()
        controller.onPlaybackEvents() // A stale visit may also have the same URL.
        loaded = null
        controller.onPlaybackEvents()
        assertWrites(channel)

        loaded = LocalMediaItemTag.of(next).asMediaItem()
        controller.onPlaybackEvents()
        assertWrites(channel, next)
        selectedQueue = null
        controller.onPlaybackEvents()
        assertWrites(channel, next)
    }

    @Test
    fun localRadioAndRemotePlaybackDoNotEnterTheTvHistoryWriter() {
        val local = PlayQueueItem.localMedia("Local", "content://media/video/42", 120, "Artist", null, null, "video/mp4", 42, true, null)
        val radio = PlayQueueItem.radioStation("Radio", "https://radio.example/live", null, false, null)
        playing = true
        for (item in listOf(local, radio)) {
            selectedQueue = LocalMediaPlayQueue(listOf(item), 0)
            controller.beginQueue(requireNotNull(selectedQueue))
            loaded = LocalMediaItemTag.of(item).asMediaItem()
            controller.onPlaybackEvents()
        }
        val remote = PlayQueueItem(StreamInfoItem(0, "https://video.example/watch", "Video", StreamType.VIDEO_STREAM))
        selectedQueue = LocalMediaPlayQueue(listOf(remote), 0)
        controller.beginQueue(requireNotNull(selectedQueue))
        loaded = MediaItem.fromUri(remote.url)
        controller.onPlaybackEvents()
        loaded = LocalMediaItemTag.of(channel).asMediaItem()
        controller.onPlaybackEvents() // A late TV event cannot override the new remote selection.
        assertWrites()
    }

    @Test
    fun privateTvQueueDoesNotWriteAfterLeavingIncognitoButNewPublicQueueCan() {
        IncognitoMode.setEnabled(context, true)
        IncognitoMode.setEnabled(context, false)
        playing = true
        loaded = LocalMediaItemTag.of(channel).asMediaItem()
        controller.onPlaybackEvents()
        assertWrites()

        val next = tv("public")
        selectedQueue = LocalMediaPlayQueue(listOf(next), 0)
        controller.beginQueue(requireNotNull(selectedQueue))
        loaded = LocalMediaItemTag.of(next).asMediaItem()
        controller.onPlaybackEvents()
        assertWrites(next)
    }

    private fun assertWrites(vararg expected: PlayQueueItem) {
        assertEquals(expected.size, writers.constructed().size)
        expected.zip(writers.constructed()).forEach { (item, writer) ->
            verify(writer).onViewed(same(item) ?: item)
            verifyNoMoreInteractions(writer)
        }
    }

    private fun tv(id: String) = PlayQueueItem.liveTv("Channel $id", "https://tv.example/$id", "News", "application/x-mpegURL", null)
}
