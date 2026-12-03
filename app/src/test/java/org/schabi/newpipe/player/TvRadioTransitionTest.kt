/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.Surface
import android.view.SurfaceHolder
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ExoTimeoutException
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.media3.exoplayer.video.PlaceholderSurface
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import com.google.android.material.bottomsheet.BottomSheetBehavior
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.functions.Action
import io.reactivex.rxjava3.functions.Consumer
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.Mockito.RETURNS_SELF
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.framework
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockConstruction
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.spy
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.mockito.Mockito.withSettings
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSurfaceView
import org.schabi.newpipe.App
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.error.ErrorPanelHelper
import org.schabi.newpipe.fragments.detail.DetailNavigationHistory
import org.schabi.newpipe.fragments.detail.TabAdapter
import org.schabi.newpipe.fragments.detail.VideoDetailFragment
import org.schabi.newpipe.player.helper.PlayerDataSource
import org.schabi.newpipe.player.helper.PlayerHolder
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.ui.BackgroundPlayerUi
import org.schabi.newpipe.player.ui.MainPlayerUi
import org.schabi.newpipe.player.ui.PlayerUiList
import org.schabi.newpipe.player.ui.PopupPlayerUi
import org.schabi.newpipe.util.NavigationHelper

/**
 * Exercises the service intent, player controllers, actual UI teardown and detail callbacks.
 * Media3, browser/notification setup and persistence/cache work are isolated from the transition.
 * Surface-detach failure is injected at the engine boundary; no device decoder is exercised.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h800dp-port")
@OptIn(DelicateCoilApi::class, ExperimentalCoilApi::class)
class TvRadioTransitionTest {
    private lateinit var activityController: ActivityController<AppCompatActivity>
    private lateinit var activity: AppCompatActivity
    private lateinit var service: PlayerService
    private lateinit var player: Player
    private lateinit var history: PlayerHistoryController
    private lateinit var holder: PlayerHolder
    private lateinit var detail: VideoDetailFragment
    private lateinit var binding: FragmentVideoDetailBinding
    private lateinit var errors: ErrorPanelHelper
    private lateinit var images: ImageLoader
    private val resources = mutableListOf<AutoCloseable>()
    private val engines = mutableListOf<Engine>()
    private val stack = VideoDetailFragment::class.java.getDeclaredField("stack").apply { isAccessible = true }
    private val appInstance = App::class.java.getDeclaredField("instance").apply { isAccessible = true }
    private var previousStack: Any? = null
    private var previousApp: Any? = null
    private val channel = PlayQueueItem.liveTv("TV channel", "https://tv.example/live.m3u8", "News", "application/x-mpegURL", null)

    @Before
    fun setUp() {
        previousApp = appInstance.get(null)
        previousStack = stack.get(null)
        stack.set(null, DetailNavigationHistory())
        activityController = Robolectric.buildActivity(AppCompatActivity::class.java)
        activity = activityController.get().apply { setTheme(R.style.DarkTheme) }
        activityController.setup().visible()
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        images = ImageLoader.Builder(activity)
            .mainCoroutineContext(Dispatchers.Unconfined)
            .coroutineContext(Dispatchers.Unconfined)
            .components { add(Interceptor { chain -> SuccessResult(bitmap.asImage(), chain.request) }) }
            .build()
        SingletonImageLoader.setUnsafe(images)
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }

        resources += mockConstruction(PlayerDataSource::class.java)
        appInstance.set(null, mock(App::class.java))
        resources += mockConstruction(PlayerHistoryController::class.java) { controller, _ -> history = controller }
        // Stock Robolectric holders return null outputs. Supply an available Surface while
        // retaining their real callback registration and dispatch, without a custom View shadow.
        resources += mockConstruction(ShadowSurfaceView.FakeSurfaceHolder::class.java, withSettings().defaultAnswer(CALLS_REAL_METHODS)) { holder, _ ->
            field(holder, "callbacks", mutableSetOf<SurfaceHolder.Callback>())
            val surface = mock(Surface::class.java).also { `when`(it.isValid).thenReturn(true) }
            doReturn(surface).`when`(holder).surface
            doReturn(Rect(0, 0, 320, 180)).`when`(holder).surfaceFrame
        }
        val placeholders = mockStatic(PlaceholderSurface::class.java).also(resources::add)
        placeholders.`when`<PlaceholderSurface> { PlaceholderSurface.newInstanceV17(any(), anyBoolean()) }
            .thenAnswer { mock(PlaceholderSurface::class.java) }
        resources += mockConstruction(ExoPlayer.Builder::class.java, withSettings().defaultAnswer(RETURNS_SELF)) { builder, _ ->
            val engine = Engine { player.playQueue?.item }.also(engines::add)
            `when`(builder.build()).thenReturn(engine.value)
        }
        // The service's actual onStartCommand/cleanup methods run. Its browser-only setup is
        // irrelevant to an already connected foreground player, so no browser engine is created.
        service = Robolectric.buildService(PlayerService::class.java).get().apply { setTheme(R.style.DarkTheme) }
        player = Player(service, mock(MediaLibrarySession::class.java), mock(Media3Player::class.java))
        field(player, "playerUis", PlayerUiList())
        field(service, "player", player)
        holder = PlayerHolder::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        field(holder, "playerService", service)

        detail = spy(VideoDetailFragment.getInstance(channel.serviceId, channel.url, channel.title, null))
        doReturn(activity).`when`(detail).requireContext()
        doReturn(activity).`when`(detail).requireActivity()
        doReturn(activity.resources).`when`(detail).resources
        field(detail, "activity", activity)
        binding = FragmentVideoDetailBinding.inflate(LayoutInflater.from(activity))
        activity.setContentView(binding.root)
        doReturn(binding.root).`when`(detail).view
        field(detail, "binding", binding)
        field(detail, "detailNavigation", binding.root.findViewById<View>(R.id.detail_navigation))
        field(detail, "pageAdapter", TabAdapter(activity.supportFragmentManager))
        field(detail, "bottomSheetBehavior", BottomSheetBehavior<FrameLayout>().apply { state = BottomSheetBehavior.STATE_EXPANDED })
        field(detail, "bottomSheetState", BottomSheetBehavior.STATE_EXPANDED)
        field(detail, "player", player)
        field(detail, "playerService", service)
        field(detail, "playerHolder", holder)
        errors = ErrorPanelHelper(detail, binding.root, Runnable { detail.reloadContent() })
        field(detail, "errorPanelHelper", errors)
        detail.setAutoPlay(false)
        holder.setListener(detail)
    }

    @After
    fun tearDown() {
        try {
            if (::player.isInitialized) {
                if (::holder.isInitialized) holder.setListener(null)
                player.destroy()
            }
            if (::detail.isInitialized && ::binding.isInitialized) detail.onDestroyView()
            if (::errors.isInitialized) errors.dispose()
            if (::activityController.isInitialized) activityController.pause().stop().destroy()
            if (::images.isInitialized) images.shutdown()
            SingletonImageLoader.reset()
            RxJavaPlugins.reset()
        } finally {
            resources.asReversed().forEach(AutoCloseable::close)
            stack.set(null, previousStack)
            appInstance.set(null, previousApp)
            framework().clearInlineMocks()
        }
    }

    @Test
    fun minimizedTvCanBeReplacedByRadioAndAnotherStationWithoutStaleSurfaceOrControls() {
        startAndMinimizeTv()
        assertRadioTransition(station("first"))
        assertRadioTransition(station("second"))
    }

    @Test
    fun dismissedTvCanReconnectToDirectRadioWithoutOpeningAnotherDetailPage() {
        startAndMinimizeTv()
        val retiredPlayer = player
        val retiredQueue = player.playQueue!!
        invoke(detail, "cleanUp")
        drain()
        assertNull(service.player)
        assertNull(fieldValue(detail, "player"))

        // Neither stale metadata nor a retired player's connection may revive the closed item.
        detail.onPlayerConnected(retiredPlayer, false)
        detail.onQueueUpdate(retiredQueue)
        detail.onMetadataUpdate(LocalMediaItemTag.of(channel), retiredQueue)
        assertNull(fieldValue(detail, "player"))
        assertNull(fieldValue(detail, "playQueue"))

        // Android Auto may retain the service itself; the new playback engine still reconnects
        // through the real PlayerHolder relay, before its queue has been installed.
        player = Player(service, mock(MediaLibrarySession::class.java), mock(Media3Player::class.java))
        field(player, "playerUis", PlayerUiList())
        field(service, "player", player)
        holder.setListener(detail)
        assertSame(player, fieldValue(detail, "player"))
        assertRadioTransition(station("after-dismissal"))
        assertRadioTransition(station("after-replacement"))
    }

    @Test
    fun replacingPopupPlaybackKeepsTheBoundDetailsMetadataAndControls() {
        dispatch(channel, PlayerType.POPUP)
        val popup = player.UIs().get(PopupPlayerUi::class.java).orElseThrow()
        val replacement = PlayQueueItem.liveTv("Replacement TV", "https://tv.example/next.m3u8", "Music", "application/x-mpegURL", null)
        dispatch(replacement, PlayerType.POPUP)
        assertSame(popup, player.UIs().get(PopupPlayerUi::class.java).orElseThrow())
        assertEquals(replacement.title, binding.overlayTitleTextView.text.toString())
        assertEquals(replacement.title, binding.detailVideoTitleView.text.toString())
        assertTrue(binding.directStreamDetails.directStreamPlayPause.isEnabled)
        assertSame(player, fieldValue(detail, "player"))
    }

    @Test
    fun retiringTvSurfaceFailureCannotShutDownTheIncomingRadioSession() {
        startAndMinimizeTv()
        val oldEngine = engines.last()
        oldEngine.failOnSurfaceDetach = true
        val result = runCatching { assertRadioTransition(station("first")) }
        assertTrue("The old engine must actually encounter the simulated detach timeout", oldEngine.surfaceDetachFailures > 0)
        result.exceptionOrNull()?.let { throw AssertionError("Radio replacement failed", it) }
        assertRadioTransition(station("second"))
    }

    @Test
    fun sameQueueModeSwitchAndExplicitSeekReuseTheEngineAndAttachTheMainView() {
        dispatch(channel, PlayerType.MAIN)
        val engine = player.exoPlayer
        val queue = player.playQueue

        dispatch(channel, PlayerType.AUDIO)
        assertSame(engine, player.exoPlayer)
        assertSame(queue, player.playQueue)
        assertTrue(player.UIs().get(BackgroundPlayerUi::class.java).isPresent)

        dispatch(channel, PlayerType.MAIN, recoveryPosition = 27_000L)
        assertSame(engine, player.exoPlayer)
        assertSame(queue, player.playQueue)
        assertTrue(player.UIs().get(BackgroundPlayerUi::class.java).isEmpty)
        assertSame(binding.playerPlaceholder, player.UIs().get(MainPlayerUi::class.java).orElseThrow().binding.root.parent)
        verify(engine).seekTo(0, 27_000L)
    }

    @Test
    fun asynchronousHistoryRestoreKeepsTheNewUiSetupBeforePlaybackStarts() {
        dispatch(station("before-resume"), PlayerType.AUDIO)
        val oldEngine = player.exoPlayer
        val oldQueue = player.playQueue
        var restore: Action? = null
        doAnswer {
            restore = it.getArgument(3)
            Disposable.empty()
        }.`when`(history).restoreStreamState(
            any() ?: channel,
            any() ?: Consumer<PlaybackResumeState> {},
            any() ?: Consumer<Throwable> {},
            any() ?: Action {}
        )

        dispatch(channel, PlayerType.MAIN, resume = true)
        assertNotNull(restore)
        assertSame(oldQueue, player.playQueue)
        val ui = player.UIs().get(MainPlayerUi::class.java).orElseThrow()
        assertSame(binding.playerPlaceholder, ui.binding.root.parent)

        restore!!.run()
        drain()
        assertNotSame(oldEngine, player.exoPlayer)
        assertTrue(channel.isSameItem(player.playQueue?.item))
        assertSame(ui, player.UIs().get(MainPlayerUi::class.java).orElseThrow())
        assertSame(binding.playerPlaceholder, ui.binding.root.parent)
        assertTrue(player.isPlaying)
    }

    @Test
    fun delayedTvHistoryCannotReplaceANewerRadioStation() {
        dispatch(station("before-resume"), PlayerType.AUDIO)
        var restore: Action? = null
        val lookup = Disposable.empty()
        doAnswer {
            restore = it.getArgument(3)
            lookup
        }.`when`(history).restoreStreamState(
            any() ?: channel,
            any() ?: Consumer<PlaybackResumeState> {},
            any() ?: Consumer<Throwable> {},
            any() ?: Action {}
        )

        dispatch(channel, PlayerType.MAIN, resume = true)
        assertNotNull(restore)
        assertRadioTransition(station("latest"))
        val latestEngine = player.exoPlayer
        val latestQueue = player.playQueue
        assertTrue(lookup.isDisposed)

        restore!!.run()
        drain()
        assertSame(player, service.player)
        assertSame(latestEngine, player.exoPlayer)
        assertSame(latestQueue, player.playQueue)
        assertTrue(player.UIs().get(MainPlayerUi::class.java).isEmpty)
        assertTrue(player.UIs().get(BackgroundPlayerUi::class.java).isPresent)
        assertTrue(player.isPlaying)
    }

    @Test
    fun anErrorFromTheActiveRadioEngineStillStopsPlayback() {
        assertRadioTransition(station("active"))
        engines.last().reportError(PlaybackException("Current station failed", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED))
        drain()
        assertNull(service.player)
        assertTrue(player.exoPlayerIsNull())
    }

    private fun startAndMinimizeTv() {
        dispatch(channel, PlayerType.MAIN)
        val ui = player.UIs().get(MainPlayerUi::class.java).orElseThrow()
        assertSame(binding.playerPlaceholder, ui.binding.root.parent)
        field(detail, "bottomSheetState", BottomSheetBehavior.STATE_COLLAPSED)
        invoke(detail, "updateMinimizedVideo")
        drain()
        assertSame(binding.overlayVideo, ui.binding.videoSurfaceContainer.parent)
        assertEquals(View.VISIBLE, binding.overlayVideo.visibility)
        assertEquals(0f, binding.overlayThumbnail.alpha, 0f)
    }

    private fun assertRadioTransition(item: PlayQueueItem) {
        dispatch(item, PlayerType.AUDIO)
        assertSame("The service retains the player that accepted the station", player, service.player)
        // Player intents serialize their queue; compare the received item by stream identity.
        val selected = player.playQueue?.item
        assertTrue("Expected selected station ${item.url}, was ${selected?.url}", item.isSameItem(selected))
        assertSame("Playback follows the selected received queue item", selected, player.currentItem)
        assertEquals(PlayerType.AUDIO, player.playerType)
        assertEquals(PlaybackPresentationMode.AUDIO_BACKGROUND, player.playbackPresentationMode)
        assertTrue(player.UIs().get(MainPlayerUi::class.java).isEmpty)
        assertTrue(player.UIs().get(BackgroundPlayerUi::class.java).isPresent)
        assertTrue(player.isPlaying)
        assertEquals(View.GONE, binding.overlayVideo.visibility)
        assertEquals(0, binding.overlayVideo.childCount)
        assertEquals(1f, binding.overlayThumbnail.alpha, 0f)
        assertEquals(item.title, binding.overlayTitleTextView.text.toString())
        assertEquals(item.title, binding.detailVideoTitleView.text.toString())
        assertTrue(binding.directStreamDetails.directStreamPlayPause.isEnabled)
        assertTrue(binding.directStreamDetails.directStreamInformation.isEnabled)
        assertEquals(View.GONE, binding.directStreamDetails.directStreamTvModes.visibility)
        assertNotNull(player.exoPlayer)
        assertFalse(player.playQueue!!.isDisposed)
        assertTrue(binding.directStreamDetails.directStreamPlayPause.performClick())
        drain()
        assertFalse(player.playWhenReady)
        assertTrue(binding.directStreamDetails.directStreamPlayPause.performClick())
        drain()
        assertTrue(player.isPlaying)
        assertSame(selected, player.playQueue?.item)
    }

    private fun dispatch(item: PlayQueueItem, type: PlayerType, resume: Boolean = false, recoveryPosition: Long? = null) {
        val queue = LocalMediaPlayQueue(listOf(item), 0).apply {
            recoveryPosition?.let { setRecovery(0, it) }
        }
        val intent = NavigationHelper.getPlayerIntent(service, PlayerService::class.java, queue, PlayerIntentType.AllOthers)
            .putExtra(Player.PLAYER_TYPE, type)
            .putExtra(Player.RESUME_PLAYBACK, resume)
            // Foreground notification construction is outside this transition's ownership.
            .putExtra(PlayerService.SHOULD_START_FOREGROUND_EXTRA, false)
        service.onStartCommand(intent, 0, 1)
        drain()
    }

    private fun drain() = shadowOf(Looper.getMainLooper()).idle()

    private fun station(name: String) = PlayQueueItem.radioStation(name, "https://radio.example/$name", "Country · Language", false, null)

    /** Readiness is posted after queue synchronization; Media3's detach failure is synchronous. */
    private class Engine(private val selected: () -> PlayQueueItem?) {
        val value = mock(ExoPlayer::class.java)
        var failOnSurfaceDetach = false
        var surfaceDetachFailures = 0
        private val listeners = mutableSetOf<Media3Player.Listener>()
        private var item: MediaItem? = null
        private var timeline: Timeline = Timeline.EMPTY
        private var playbackState = Media3Player.STATE_IDLE
        private var playWhenReady = true
        private var released = false
        private val handler = Handler(Looper.getMainLooper())

        init {
            `when`(value.applicationLooper).thenReturn(Looper.getMainLooper())
            `when`(value.currentTimeline).thenAnswer { timeline }
            `when`(value.currentMediaItem).thenAnswer { item }
            `when`(value.currentMediaItemIndex).thenReturn(0)
            `when`(value.currentTracks).thenReturn(Tracks.EMPTY)
            `when`(value.currentCues).thenReturn(CueGroup.EMPTY_TIME_ZERO)
            `when`(value.videoSize).thenReturn(VideoSize.UNKNOWN)
            `when`(value.playbackParameters).thenReturn(PlaybackParameters.DEFAULT)
            `when`(value.playbackState).thenAnswer { playbackState }
            `when`(value.playWhenReady).thenAnswer { playWhenReady }
            `when`(value.isPlaying).thenAnswer { playWhenReady && playbackState == Media3Player.STATE_READY }
            `when`(value.duration).thenReturn(C.TIME_UNSET)
            `when`(value.isCurrentMediaItemLive).thenReturn(true)
            `when`(value.isCurrentMediaItemDynamic).thenReturn(true)
            doAnswer {
                listeners += it.getArgument<Media3Player.Listener>(0)
                null
            }.`when`(value).addListener(any())
            doAnswer {
                listeners -= it.getArgument<Media3Player.Listener>(0)
                null
            }.`when`(value).removeListener(any())
            doAnswer {
                setReady(it.getArgument(0))
                null
            }.`when`(value).setPlayWhenReady(anyBoolean())
            doAnswer {
                setReady(true)
                null
            }.`when`(value).play()
            doAnswer {
                setReady(false)
                null
            }.`when`(value).pause()
            doAnswer {
                item = selected()?.let { LocalMediaItemTag.of(it).asMediaItem() }
                timeline = SinglePeriodTimeline(C.TIME_UNSET, false, true, true, null, requireNotNull(item))
                null
            }.`when`(value).setMediaSource(any(MediaSource::class.java), anyBoolean())
            doAnswer {
                handler.post {
                    if (!released) {
                        playbackState = Media3Player.STATE_READY
                        val events = Media3Player.Events(FlagSet.Builder().add(Media3Player.EVENT_MEDIA_ITEM_TRANSITION).build())
                        listeners.toList().forEach { it.onPlaybackStateChanged(playbackState) }
                        listeners.toList().forEach { it.onEvents(value, events) }
                    }
                }
                null
            }.`when`(value).prepare()
            doAnswer {
                playbackState = Media3Player.STATE_IDLE
                null
            }.`when`(value).stop()
            doAnswer {
                released = true
                listeners.clear()
                handler.removeCallbacksAndMessages(null)
                null
            }.`when`(value).release()
            doAnswer {
                if (failOnSurfaceDetach) {
                    failOnSurfaceDetach = false
                    surfaceDetachFailures++
                    val error = ExoPlaybackException.createForUnexpected(ExoTimeoutException(ExoTimeoutException.TIMEOUT_OPERATION_DETACH_SURFACE), PlaybackException.ERROR_CODE_TIMEOUT)
                    reportError(error)
                }
                null
            }.`when`(value).clearVideoSurface()
        }

        fun reportError(error: PlaybackException) {
            playbackState = Media3Player.STATE_IDLE
            listeners.toList().forEach { it.onPlayerError(error) }
        }

        private fun setReady(ready: Boolean) {
            if (playWhenReady == ready) return
            playWhenReady = ready
            handler.post {
                if (!released) {
                    listeners.toList().forEach {
                        it.onPlayWhenReadyChanged(ready, Media3Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                    }
                }
            }
        }
    }

    companion object {
        private fun field(target: Any, name: String, value: Any?) {
            var type: Class<*>? = target.javaClass
            while (type != null) {
                try {
                    type.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
                    return
                } catch (_: NoSuchFieldException) {
                    type = type.superclass
                }
            }
            error("Missing field: $name")
        }

        private fun invoke(target: Any, name: String) = VideoDetailFragment::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(target)

        private fun fieldValue(target: Any, name: String): Any? = VideoDetailFragment::class.java.getDeclaredField(name).apply { isAccessible = true }.get(target)
    }
}
