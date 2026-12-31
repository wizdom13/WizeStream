/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.fragments.detail

import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.content.res.Resources
import android.net.Uri
import android.util.Log
import android.view.Display
import android.view.Surface
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.ViewCompat
import androidx.core.widget.ImageViewCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.preference.PreferenceManager
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.shape.ShapeAppearanceModel
import java.util.Optional
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.Mockito.RETURNS_DEFAULTS
import org.mockito.Mockito.RETURNS_SELF
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doNothing
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.schabi.newpipe.BaseFragment
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.databinding.PlayerBinding
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.learning.LearningMode
import org.schabi.newpipe.player.PlaybackParametersController
import org.schabi.newpipe.player.PlaybackPresentationMode
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.PlayerAudioController
import org.schabi.newpipe.player.PlayerErrorController
import org.schabi.newpipe.player.PlayerMedia3ListenerController
import org.schabi.newpipe.player.PlayerMetadataController
import org.schabi.newpipe.player.PlayerService
import org.schabi.newpipe.player.SleepTimerPlaybackController
import org.schabi.newpipe.player.SponsorBlockPlaybackController
import org.schabi.newpipe.player.event.PlayerServiceEventListener
import org.schabi.newpipe.player.event.PlayerServiceExtendedEventListener
import org.schabi.newpipe.player.helper.PlayerHelper
import org.schabi.newpipe.player.helper.PlayerHolder
import org.schabi.newpipe.player.helper.PlayerRotationMode
import org.schabi.newpipe.player.mediaitem.StreamInfoTag
import org.schabi.newpipe.player.mediasource.LoadedMediaSource
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.ui.FullscreenOrientationPolicy
import org.schabi.newpipe.player.ui.FullscreenOrientationPolicy.VideoContentOrientation.UNKNOWN
import org.schabi.newpipe.player.ui.MainPlayerUi
import org.schabi.newpipe.player.ui.PlayerUi
import org.schabi.newpipe.player.ui.PlayerUiList
import org.schabi.newpipe.player.ui.StartFullscreenRequest
import org.schabi.newpipe.player.ui.VideoPlayerUi
import org.schabi.newpipe.util.DeviceUtils
import org.schabi.newpipe.views.PlaybackDimmingLayout

/** Exercise the same forwarding listener and size/playback callbacks used by the service. */
class FullscreenCallbackIntegrationTest {
    private val staticMocks = mutableListOf<AutoCloseable>()
    private lateinit var fragment: VideoDetailFragment
    private lateinit var ui: MainPlayerUi
    private lateinit var player: Player
    private lateinit var engine: ExoPlayer
    private lateinit var activity: AppCompatActivity
    private lateinit var configuration: Configuration
    private lateinit var preferences: SharedPreferences
    private lateinit var holder: PlayerHolder
    private lateinit var forwarding: PlayerServiceEventListener
    private lateinit var bottomSheet: BottomSheetBehavior<FrameLayout>
    private var tablet = false
    private var requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    @Before
    fun setUp() {
        staticMocks += mockStatic(Log::class.java)
        staticMocks += mockStatic(AppCompatResources::class.java)
        staticMocks += mockStatic(OneShotPreDrawListener::class.java)
        staticMocks += mockStatic(ViewCompat::class.java)
        staticMocks += mockStatic(ImageViewCompat::class.java)
        staticMocks += mockStatic(Class.forName("coil3.util.CoilUtils"))
        staticMocks += mockStatic(LearningMode::class.java)
        // Rendering is outside this regression; all fullscreen and listener methods stay real.
        staticMocks += mockStatic(Class.forName("org.schabi.newpipe.ktx.ViewUtils"))
        val devices = mockStatic(DeviceUtils::class.java).also { staticMocks += it }
        val helper = mockStatic(PlayerHelper::class.java).also { staticMocks += it }
        val rotation = mockStatic(PlayerRotationMode::class.java).also { staticMocks += it }
        val preferenceManager = mockStatic(PreferenceManager::class.java).also { staticMocks += it }

        fragment = mock(VideoDetailFragment::class.java, CALLS_REAL_METHODS)
        player = mock(Player::class.java) { invocation ->
            if (invocation.method.name in setOf("onVideoSizeChanged", "knownVideoSizeForCurrentItem")) {
                invocation.callRealMethod()
            } else {
                RETURNS_DEFAULTS.answer(invocation)
            }
        }
        engine = mock(ExoPlayer::class.java)
        `when`(player.getExoPlayer()).thenReturn(engine)
        `when`(player.exoPlayer).thenReturn(engine)
        `when`(engine.videoSize).thenReturn(VideoSize.UNKNOWN)
        val media3Listener = PlayerMedia3ListenerController(
            player,
            mock(PlayerAudioController::class.java),
            mock(PlayerMetadataController::class.java),
            mock(PlaybackParametersController::class.java),
            mock(SponsorBlockPlaybackController::class.java),
            mock(PlayerErrorController::class.java),
            mock(SleepTimerPlaybackController::class.java)
        )
        setField(Player::class.java, player, "media3ListenerController", media3Listener)
        val realUiMethods = setOf(
            "getPlayer",
            "initPlayer",
            "onMetadataChanged",
            "isFullscreen",
            "getVideoContentOrientation",
            "setFullscreen",
            "toggleFullscreenWithOrientation",
            "checkLandscape",
            "onPlaying",
            "onVideoSizeChanged"
        )
        ui = mock(MainPlayerUi::class.java) { invocation ->
            if (invocation.method.name in realUiMethods) invocation.callRealMethod() else RETURNS_DEFAULTS.answer(invocation)
        }
        activity = mock(AppCompatActivity::class.java)
        configuration = mock(Configuration::class.java).apply {
            orientation = Configuration.ORIENTATION_PORTRAIT
            screenWidthDp = 400
        }
        val resources = mock(Resources::class.java)
        `when`(resources.configuration).thenReturn(configuration)
        `when`(activity.resources).thenReturn(resources)
        `when`(activity.getString(R.string.play)).thenReturn("Play")
        `when`(activity.getString(R.string.prefer_original_video_titles_key)).thenReturn("prefer_original_video_titles")
        `when`(activity.requestedOrientation).thenAnswer { requestedOrientation }
        doAnswer {
            requestedOrientation = it.getArgument(0)
            null
        }.`when`(activity).setRequestedOrientation(org.mockito.ArgumentMatchers.anyInt())
        doReturn(resources).`when`(fragment).resources
        doReturn(activity).`when`(fragment).requireContext()
        doReturn(true).`when`(fragment).isAdded
        doReturn(true).`when`(fragment).isResumed
        doNothing().`when`(fragment).onFullscreenStateChanged(anyBoolean())
        doNothing().`when`(fragment).refreshFullscreenLayout(anyBoolean())
        devices.`when`<Boolean> { DeviceUtils.isTablet(activity) }.thenAnswer { tablet }
        devices.`when`<Boolean> { DeviceUtils.isLandscape(activity) }
            .thenAnswer { configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }
        helper.`when`<Boolean> { PlayerHelper.globalScreenOrientationLocked(activity) }.thenReturn(true)
        rotation.`when`<PlayerRotationMode> { PlayerRotationMode.get(activity) }.thenReturn(PlayerRotationMode.FIXED)
        preferences = mock(SharedPreferences::class.java)
        `when`(preferences.getString("fullscreen_orientation_preference", "auto")).thenReturn("auto")
        `when`(preferences.getBoolean("prefer_original_video_titles", false)).thenReturn(false)
        preferenceManager.`when`<SharedPreferences> { PreferenceManager.getDefaultSharedPreferences(activity) }.thenReturn(preferences)

        val root = mock(FrameLayout::class.java)
        `when`(root.context).thenReturn(activity)
        doAnswer {
            it.getArgument<Runnable>(0).run()
            true
        }.`when`(root).post(any(Runnable::class.java))
        val binding = mock(FragmentVideoDetailBinding::class.java)
        `when`(binding.root).thenReturn(root)
        listOf("overlayPlayPauseButton", "overlayVideo", "overlayThumbnail", "detailThumbnailRootLayout")
            .forEach { mockField(FragmentVideoDetailBinding::class.java, binding, it) }
        @Suppress("UNCHECKED_CAST")
        val sheet = mock(BottomSheetBehavior::class.java) as BottomSheetBehavior<FrameLayout>
        bottomSheet = sheet
        `when`(bottomSheet.state).thenReturn(BottomSheetBehavior.STATE_EXPANDED)
        setField(VideoDetailFragment::class.java, fragment, "startFullscreenRequest", startup)
        setField(BaseFragment::class.java, fragment, "activity", activity)
        setField(VideoDetailFragment::class.java, fragment, "binding", binding)
        setField(VideoDetailFragment::class.java, fragment, "player", player)
        setField(VideoDetailFragment::class.java, fragment, "bottomSheetBehavior", bottomSheet)
        setField(VideoDetailFragment::class.java, fragment, "bottomSheetState", BottomSheetBehavior.STATE_EXPANDED)
        setField(VideoDetailFragment::class.java, fragment, "lastStableBottomSheetState", BottomSheetBehavior.STATE_EXPANDED)
        setField(VideoDetailFragment::class.java, fragment, "pendingFullscreenState", FullscreenOrientationPolicy.KEEP_FULLSCREEN_STATE)
        mockField(VideoDetailFragment::class.java, fragment, "minimizedVideoSurface")

        val playerRoot = mock(PlaybackDimmingLayout::class.java)
        val parent = mock(ViewGroup::class.java)
        `when`(parent.context).thenReturn(activity)
        `when`(playerRoot.parent).thenReturn(parent)
        doReturn(Optional.of(playerRoot)).`when`(fragment).getRoot()
        val playerBinding = mock(PlayerBinding::class.java)
        `when`(playerBinding.root).thenReturn(playerRoot)
        listOf(
            "surfaceView", "screenRotationButton", "reverseLandscapeButton", "videoSurfaceContainer",
            "playbackSeekBar",
            "loadingPanel", "currentDisplaySeek", "playPauseButton", "touchLockButton", "touchLockOverlay",
            "commentsButton", "playbackControlRoot", "metadataView", "playerCloseButton", "qualityTextView",
            "titleTextView", "channelTextView", "channelAvatarView", "playWithKodi",
            "openInBrowser", "learningNoteButton", "shareShortcut"
        ).forEach { mockField(PlayerBinding::class.java, playerBinding, it) }
        // Title binding now reads the optional title-restoration preference from the view context.
        `when`(playerBinding.titleTextView.context).thenReturn(activity)
        // The shared avatar binder reads the view's preferences and original Material shape.
        `when`(playerBinding.channelAvatarView.context).thenReturn(activity)
        `when`(playerBinding.channelAvatarView.shapeAppearanceModel).thenReturn(mock(ShapeAppearanceModel::class.java, RETURNS_SELF))
        setField(PlayerUi::class.java, ui, "player", player)
        setField(PlayerUi::class.java, ui, "context", activity)
        setField(VideoPlayerUi::class.java, ui, "binding", playerBinding)
        listOf(
            "qualityFeedback", "replayHeatmapController", "danmakuController", "chapterController", "chapterOverlay",
            "playerUiTheme", "dualCaptionController", "videoSurface", "seekbarPreviewThumbnailHolder",
            "playbackTimeDisplay", "artworkPrivacy"
        )
            .forEach { mockField(VideoPlayerUi::class.java, ui, it) }
        mockField(MainPlayerUi::class.java, ui, "ambientMode")
        mockField(MainPlayerUi::class.java, ui, "tabletAutoFullscreen")
        setField(MainPlayerUi::class.java, ui, "videoContentOrientation", UNKNOWN)
        setField(MainPlayerUi::class.java, ui, "videoOrientationStreamKey", "0:https://example.com/one")
        `when`(ui.isAutomaticFullscreenAllowed(activity)).thenAnswer { !tablet }
        `when`(ui.parentActivity).thenReturn(Optional.empty())
        `when`(player.UIs()).thenReturn(PlayerUiList(ui))
        `when`(player.videoPlayerSelected()).thenReturn(true)
        `when`(player.playbackPresentationMode).thenReturn(PlaybackPresentationMode.VIDEO)
        val initialItem = item("one")
        `when`(player.currentItem).thenReturn(initialItem)
        val queue = mock(PlayQueue::class.java)
        `when`(queue.item).thenAnswer { player.currentItem }
        `when`(player.playQueue).thenReturn(queue)
        `when`(engine.currentMediaItem).thenReturn(mediaItem(streamInfo("one")))

        // Use the actual holder, so default interface methods cannot hide omitted forwarding.
        val service = mock(PlayerService::class.java)
        setField(VideoDetailFragment::class.java, fragment, "playerService", service)
        `when`(service.player).thenReturn(player)
        doNothing().`when`(fragment).onServiceConnected(service)
        holder = PlayerHolder::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        setField(PlayerHolder::class.java, holder, "playerService", service)
        holder.setListener(fragment)
        forwarding = getField(PlayerHolder::class.java, holder, "internalListener") as PlayerServiceEventListener
        verify(player).setFragmentListener(forwarding)
        `when`(player.fragmentListener).thenReturn(Optional.of(forwarding))
    }

    @After
    fun tearDown() {
        staticMocks.asReversed().forEach { it.close() }
    }

    private val startup = StartFullscreenRequest()

    @Test
    fun startupUsesLandscapeSizeReceivedBeforeAttachment() {
        cacheSizeBeforeMainUiAttachment(VideoSize(1920, 1080))
        // The initial UI list exposes the UI before initPlayer restores its dimensions.
        `when`(player.UIs()).thenReturn(PlayerUiList(ui))
        assertEquals(UNKNOWN, ui.videoContentOrientation)
        startup.request(player.currentItem)
        startup.apply(ui) { fragment.onScreenRotationButtonClicked(true) }
        assertTrue(ui.isFullscreen)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, requestedOrientation)
        rotate(Configuration.ORIENTATION_LANDSCAPE)
        ui.toggleFullscreenWithOrientation()
        playbackUpdate()
        assertFalse(ui.isFullscreen)
    }

    @Test
    fun exitBeforePostedStartupPreventsPortraitReentry() {
        player.onVideoSizeChanged(VideoSize(720, 1280))
        ui.toggleFullscreenWithOrientation()
        assertTrue(ui.isFullscreen)
        startup.request(player.currentItem)
        assertTrue(fragment.onBackPressed())
        startup.apply(ui) { fragment.onScreenRotationButtonClicked(true) }
        assertFalse(ui.isFullscreen)
    }

    @Test
    fun lateLandscapeRotationCannotUndoExitDuringStartup() {
        player.onVideoSizeChanged(VideoSize(1920, 1080))
        startup.request(player.currentItem)
        startup.apply(ui) { fragment.onScreenRotationButtonClicked(true) }
        assertTrue(ui.isFullscreen)
        ui.toggleFullscreenWithOrientation()
        playbackUpdate()
        rotate(Configuration.ORIENTATION_LANDSCAPE)
        ui.onPlaying()
        assertFalse(ui.isFullscreen)
    }

    @Test
    @Suppress("DEPRECATION")
    fun reverseLandscapeRequestPassesThroughHolderAndKeepsFullscreen() {
        val windowManager = mock(WindowManager::class.java)
        val display = mock(Display::class.java)
        `when`(activity.windowManager).thenReturn(windowManager)
        `when`(windowManager.defaultDisplay).thenReturn(display)
        `when`(display.rotation).thenReturn(Surface.ROTATION_90)

        forwarding.onReverseLandscapeRequested()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requestedOrientation)

        ui.toggleFullscreenWithOrientation()
        rotate(Configuration.ORIENTATION_LANDSCAPE)
        assertTrue(ui.isFullscreen)

        forwarding.onReverseLandscapeRequested()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE, requestedOrientation)
        assertTrue(ui.isFullscreen)
        assertNoPendingTransition()

        `when`(display.rotation).thenReturn(Surface.ROTATION_270)
        forwarding.onReverseLandscapeRequested()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, requestedOrientation)
        assertTrue(ui.isFullscreen)

        ui.toggleFullscreenWithOrientation()
        assertFalse(ui.isFullscreen)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requestedOrientation)
    }

    @Test
    fun latePortraitDimensionsLockFullscreenWithoutAnInitialLandscapeRequest() {
        ui.toggleFullscreenWithOrientation()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requestedOrientation)
        assertTrue(ui.isFullscreen)

        player.onVideoSizeChanged(VideoSize(720, 1280))

        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, requestedOrientation)
        assertTrue(ui.isFullscreen)
        assertNoPendingTransition()
        verify(fragment).onVideoContentOrientationChanged()
    }

    @Test
    fun streamMetadataEnablesSharingAfterMainUiAttachment() {
        val (info, uis) = cacheSizeBeforeMainUiAttachment(VideoSize(1280, 720))
        uis.addAndPrepare(ui)
        uis.call { it.onMetadataChanged(info) }
        val binding = getField(VideoPlayerUi::class.java, ui, "binding") as PlayerBinding
        verify(binding.shareShortcut).available = true
    }

    @Test
    fun attachingMainUiAfterPortraitSizeArrivedRestoresAutoFullscreenWithoutAnotherSizeEvent() {
        val (info, uis) = cacheSizeBeforeMainUiAttachment(VideoSize(720, 1280))
        uis.addAndPrepare(ui)
        uis.call { it.onMetadataChanged(info) }

        assertEquals(FullscreenOrientationPolicy.VideoContentOrientation.PORTRAIT, ui.videoContentOrientation)
        ui.toggleFullscreenWithOrientation()

        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, requestedOrientation)
        assertTrue(ui.isFullscreen)
        assertNoPendingTransition()
    }

    @Test
    fun canonicalMetadataRestoresPortraitForItsOriginalQueueUrl() {
        val info = streamInfo("canonical")
        val current = item("one")
        val source = mock(LoadedMediaSource::class.java)
        org.mockito.BDDMockito.given(source.stream).willReturn(current)
        org.mockito.BDDMockito.given(player.currentItem).willReturn(current)
        val media = MediaItem.Builder().setUri(mock(Uri::class.java))
            .setTag(StreamInfoTag.of(info).withExtras(source)).build()
        org.mockito.BDDMockito.given(engine.currentMediaItem).willReturn(media)
        val uis = PlayerUiList()
        org.mockito.BDDMockito.given(player.UIs()).willReturn(uis)
        setField(MainPlayerUi::class.java, ui, "videoOrientationStreamKey", null)
        player.onVideoSizeChanged(VideoSize(720, 1280))

        uis.addAndPrepare(ui)
        uis.call { it.onMetadataChanged(info) }
        ui.toggleFullscreenWithOrientation()

        assertEquals(FullscreenOrientationPolicy.VideoContentOrientation.PORTRAIT, ui.videoContentOrientation)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, requestedOrientation)
        assertTrue(ui.isFullscreen)
    }

    @Test
    fun metadataAfterAttachmentCorrectsAnEarlierUnknownFullscreenRequest() {
        `when`(player.UIs()).thenReturn(PlayerUiList())
        ui.toggleFullscreenWithOrientation()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requestedOrientation)

        val (info, uis) = cacheSizeBeforeMainUiAttachment(VideoSize(720, 1280))
        uis.addAndPrepare(ui)
        uis.call { it.onMetadataChanged(info) }

        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, requestedOrientation)
        assertTrue(ui.isFullscreen)
        assertNoPendingTransition()
    }

    @Test
    fun cachedPortraitDimensionsDoNotOverrideForcedLandscapeOrEnterFullscreenWhileUpright() {
        val (info, uis) = cacheSizeBeforeMainUiAttachment(VideoSize(720, 1280))
        `when`(preferences.getString("fullscreen_orientation_preference", "auto")).thenReturn("landscape")
        uis.addAndPrepare(ui)
        uis.call { it.onMetadataChanged(info) }
        ui.onPlaying()
        assertFalse(ui.isFullscreen)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requestedOrientation)

        ui.toggleFullscreenWithOrientation()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, requestedOrientation)
        rotate(Configuration.ORIENTATION_LANDSCAPE)
        assertTrue(ui.isFullscreen)
    }

    @Test
    fun cachedLandscapeDimensionsStillHonorForcedPortrait() {
        val (info, uis) = cacheSizeBeforeMainUiAttachment(VideoSize(1280, 720))
        `when`(preferences.getString("fullscreen_orientation_preference", "auto")).thenReturn("portrait")
        uis.addAndPrepare(ui)
        uis.call { it.onMetadataChanged(info) }

        ui.toggleFullscreenWithOrientation()

        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, requestedOrientation)
        assertTrue(ui.isFullscreen)
        assertNoPendingTransition()
    }

    @Test
    fun metadataForAnotherItemCannotReuseThePreviousPortraitSize() {
        val (info, uis) = cacheSizeBeforeMainUiAttachment(VideoSize(720, 1280))
        uis.addAndPrepare(ui)
        uis.call { it.onMetadataChanged(info) }
        assertEquals(FullscreenOrientationPolicy.VideoContentOrientation.PORTRAIT, ui.videoContentOrientation)

        val next = streamInfo("two")
        val nextItem = item("two")
        `when`(player.currentItem).thenReturn(nextItem)
        uis.call { it.onMetadataChanged(next) }
        assertEquals(UNKNOWN, ui.videoContentOrientation)

        // Even after the engine changes items, its old size must not be assigned to new metadata.
        `when`(engine.currentMediaItem).thenReturn(mediaItem(next))
        uis.call { it.onMetadataChanged(next) }
        assertEquals(UNKNOWN, ui.videoContentOrientation)

        `when`(engine.videoSize).thenReturn(VideoSize(1280, 720))
        player.onVideoSizeChanged(engine.videoSize)
        assertEquals(FullscreenOrientationPolicy.VideoContentOrientation.LANDSCAPE, ui.videoContentOrientation)
    }

    @Test
    fun cachedDimensionsAndRepeatedMetadataDoNotUndoAnExplicitFullscreenExit() {
        val (info, uis) = cacheSizeBeforeMainUiAttachment(VideoSize(720, 1280))
        uis.addAndPrepare(ui)
        uis.call { it.onMetadataChanged(info) }
        ui.toggleFullscreenWithOrientation()
        assertTrue(ui.isFullscreen)
        ui.toggleFullscreenWithOrientation()
        assertFalse(ui.isFullscreen)

        uis.call { it.onMetadataChanged(info) }
        ui.onPlaying()

        assertFalse(ui.isFullscreen)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requestedOrientation)
        assertNoPendingTransition()
    }

    @Test
    fun lateSquareDimensionsCorrectFullscreenEnteredBeforeGeometry() {
        ui.toggleFullscreenWithOrientation()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requestedOrientation)
        rotate(Configuration.ORIENTATION_LANDSCAPE)
        assertTrue(ui.isFullscreen)

        player.onVideoSizeChanged(VideoSize(1080, 1080))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, requestedOrientation)
        rotate(Configuration.ORIENTATION_PORTRAIT)

        assertTrue(ui.isFullscreen)
        assertNoPendingTransition()
    }

    @Test
    fun lateLandscapeGeometryStillRotatesAnExplicitAutoFullscreen() {
        ui.toggleFullscreenWithOrientation()
        assertTrue(ui.isFullscreen)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requestedOrientation)

        player.onVideoSizeChanged(VideoSize(1920, 1080))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, requestedOrientation)
        rotate(Configuration.ORIENTATION_LANDSCAPE)
        assertTrue(ui.isFullscreen)
        assertNoPendingTransition()
    }

    @Test
    fun knownDimensionsStillHonorAnExplicitLandscapePreference() {
        `when`(preferences.getString("fullscreen_orientation_preference", "auto")).thenReturn("landscape")
        ui.toggleFullscreenWithOrientation()
        player.onVideoSizeChanged(VideoSize(720, 1280))

        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, requestedOrientation)
        assertFalse(ui.isFullscreen)
        rotate(Configuration.ORIENTATION_LANDSCAPE)
        assertTrue(ui.isFullscreen)
    }

    @Test
    fun explicitPortraitFullscreenSurvivesAttachmentAndForegroundSynchronization() {
        `when`(preferences.getString("fullscreen_orientation_preference", "auto")).thenReturn("portrait")
        player.onVideoSizeChanged(VideoSize(1920, 1080))
        ui.toggleFullscreenWithOrientation()

        assertTrue(ui.isFullscreen)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, requestedOrientation)
        assertNoPendingTransition()

        // The fullscreen layout posts another attachment pass after the request is consumed.
        VideoDetailFragment::class.java.getDeclaredMethod("syncFullscreenWithOrientation", Optional::class.java)
            .apply { isAccessible = true }.invoke(fragment, Optional.of(ui))
        assertTrue(ui.isFullscreen)

        forwarding.onVideoPlaybackResumed()
        assertTrue(ui.isFullscreen)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, requestedOrientation)

        assertTrue(fragment.onBackPressed())
        assertFalse(ui.isFullscreen)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requestedOrientation)
    }

    @Test
    fun manualExitSurvivesPlayingAndVideoSizeCallbacksThroughTheHolder() {
        player.onVideoSizeChanged(VideoSize(1920, 1080))
        rotate(Configuration.ORIENTATION_LANDSCAPE)
        assertTrue(ui.isFullscreen)
        ui.toggleFullscreenWithOrientation()
        assertFalse(ui.isFullscreen)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requestedOrientation)
        assertTrue(forwarding.shouldSuppressAutomaticFullscreenInLandscape())

        `when`(player.isPlaying).thenReturn(true)
        ui.onPlaying()
        player.onVideoSizeChanged(VideoSize(1280, 720))
        assertFalse(ui.isFullscreen)

        rotate(Configuration.ORIENTATION_PORTRAIT)
        assertFalse(forwarding.shouldSuppressAutomaticFullscreenInLandscape())
        rotate(Configuration.ORIENTATION_LANDSCAPE)
        assertTrue(ui.isFullscreen)
        verify(player, never()).pause()
        verify(player, never()).play()
    }

    @Test
    fun tabletManualFullscreenCompletesEvenWhenAutomaticFullscreenIsDisabled() {
        tablet = true
        player.onVideoSizeChanged(VideoSize(1920, 1080))
        ui.toggleFullscreenWithOrientation()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, requestedOrientation)
        rotate(Configuration.ORIENTATION_LANDSCAPE)
        assertTrue(ui.isFullscreen)
        assertNoPendingTransition()

        assertTrue(fragment.onBackPressed())
        assertFalse(ui.isFullscreen)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requestedOrientation)
        rotate(Configuration.ORIENTATION_PORTRAIT)
        rotate(Configuration.ORIENTATION_LANDSCAPE)
        ui.onPlaying()
        assertFalse(ui.isFullscreen)
        verify(player, never()).pause()
    }

    @Test
    fun anUnreadyRequestSurvivesDetachmentAndCompletesAfterPlaybackAttachment() {
        player.onVideoSizeChanged(VideoSize(720, 1280))
        `when`(player.exoPlayerIsNull()).thenReturn(true)
        ui.toggleFullscreenWithOrientation()
        assertFalse(ui.isFullscreen)
        assertEquals(FullscreenOrientationPolicy.ENTER_FULLSCREEN, pendingState())

        holder.setListener(null)
        forwarding.onVideoContentOrientationChanged()
        playbackUpdate()
        assertFalse(ui.isFullscreen)
        assertEquals(FullscreenOrientationPolicy.ENTER_FULLSCREEN, pendingState())

        holder.setListener(fragment)
        `when`(player.exoPlayerIsNull()).thenReturn(false)
        playbackUpdate()
        assertTrue(ui.isFullscreen)
        assertNoPendingTransition()

        ui.toggleFullscreenWithOrientation()
        playbackUpdate()
        assertFalse(ui.isFullscreen)
    }

    @Test
    fun anAbsentUiRetainsTheRequestUntilTheAttachmentSynchronization() {
        `when`(player.UIs()).thenReturn(PlayerUiList())
        forwarding.onManualFullscreenButtonClicked(true)
        rotate(Configuration.ORIENTATION_LANDSCAPE)
        assertEquals(FullscreenOrientationPolicy.ENTER_FULLSCREEN, pendingState())
        assertFalse(ui.isFullscreen)

        `when`(player.UIs()).thenReturn(PlayerUiList(ui))
        // tryAddVideoPlayerView invokes this same synchronization after adding the rebuilt view.
        VideoDetailFragment::class.java.getDeclaredMethod("syncFullscreenWithOrientation", Optional::class.java)
            .apply { isAccessible = true }.invoke(fragment, Optional.of(ui))

        assertTrue(ui.isFullscreen)
        assertNoPendingTransition()
    }

    @Test
    fun lateDimensionsCannotReplaceAnExitWaitingForTheEngine() {
        player.onVideoSizeChanged(VideoSize(1920, 1080))
        rotate(Configuration.ORIENTATION_LANDSCAPE)
        `when`(player.exoPlayerIsNull()).thenReturn(true)
        ui.toggleFullscreenWithOrientation()
        assertTrue(ui.isFullscreen)
        assertEquals(FullscreenOrientationPolicy.EXIT_FULLSCREEN, pendingState())

        player.onVideoSizeChanged(VideoSize(720, 1280))
        assertEquals(FullscreenOrientationPolicy.EXIT_FULLSCREEN, pendingState())
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requestedOrientation)
        `when`(player.exoPlayerIsNull()).thenReturn(false)
        playbackUpdate()

        assertFalse(ui.isFullscreen)
        assertNoPendingTransition()
    }

    @Test
    fun aDifferentQueueItemCannotConsumeAStaleManualRequest() {
        player.onVideoSizeChanged(VideoSize(1920, 1080))
        ui.toggleFullscreenWithOrientation()
        `when`(player.currentItem).thenReturn(null)
        rotate(Configuration.ORIENTATION_LANDSCAPE)
        assertFalse(ui.isFullscreen)
        assertEquals(FullscreenOrientationPolicy.ENTER_FULLSCREEN, pendingState())

        // Late dimensions must also retain the original identity through that empty interval.
        player.onVideoSizeChanged(VideoSize(720, 1280))
        rotate(Configuration.ORIENTATION_PORTRAIT)
        assertFalse(ui.isFullscreen)
        assertEquals(FullscreenOrientationPolicy.ENTER_FULLSCREEN, pendingState())

        val replacementItem = item("two")
        `when`(player.currentItem).thenReturn(replacementItem)
        playbackUpdate()

        assertFalse(ui.isFullscreen)
        assertNoPendingTransition()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requestedOrientation)
        val originalItem = item("one")
        `when`(player.currentItem).thenReturn(originalItem)
        playbackUpdate()
        assertFalse(ui.isFullscreen)
    }

    @Test
    fun resumeReleasesAnUncompletedRotationAbandonedByTheAuthoritativeConfiguration() {
        player.onVideoSizeChanged(VideoSize(1920, 1080))
        ui.toggleFullscreenWithOrientation()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, requestedOrientation)

        forwarding.onVideoPlaybackResumed()

        assertFalse(ui.isFullscreen)
        assertNoPendingTransition()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requestedOrientation)
    }

    @Test
    fun collapsedResumeReleasesTheRotationOwnedByManualTabletFullscreen() {
        tablet = true
        player.onVideoSizeChanged(VideoSize(1920, 1080))
        ui.toggleFullscreenWithOrientation()
        rotate(Configuration.ORIENTATION_LANDSCAPE)
        `when`(bottomSheet.state).thenReturn(BottomSheetBehavior.STATE_COLLAPSED)

        forwarding.onVideoPlaybackResumed()

        assertFalse(ui.isFullscreen)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, requestedOrientation)
        assertNoPendingTransition()
        verify(player, never()).pause()
        verify(player, never()).play()
    }

    @Test
    fun onlyTheCurrentHolderListenerReceivesOrientationAndSuppressionCallbacks() {
        holder.setListener(null)
        clearInvocations(fragment)
        forwarding.onVideoContentOrientationChanged()
        assertFalse(forwarding.shouldSuppressAutomaticFullscreenInLandscape())
        verify(fragment, never()).onVideoContentOrientationChanged()

        val replacement = mock(PlayerServiceExtendedEventListener::class.java)
        `when`(replacement.shouldSuppressAutomaticFullscreenInLandscape()).thenReturn(true)
        holder.setListener(replacement)
        forwarding.onVideoContentOrientationChanged()
        assertTrue(forwarding.shouldSuppressAutomaticFullscreenInLandscape())
        verify(replacement).onVideoContentOrientationChanged()
        verify(fragment, never()).onVideoContentOrientationChanged()
    }

    private fun playbackUpdate() {
        forwarding.onPlaybackUpdate(Player.STATE_BUFFERING, 0, false, PlaybackParameters.DEFAULT)
    }

    private fun rotate(orientation: Int) {
        configuration.orientation = orientation
        fragment.onConfigurationChanged(configuration)
    }

    private fun pendingState(): Int = getField(VideoDetailFragment::class.java, fragment, "pendingFullscreenState") as Int

    private fun assertNoPendingTransition() {
        assertEquals(FullscreenOrientationPolicy.KEEP_FULLSCREEN_STATE, pendingState())
    }

    private fun item(id: String): PlayQueueItem = mock(PlayQueueItem::class.java).also {
        `when`(it.serviceId).thenReturn(0)
        `when`(it.url).thenReturn("https://example.com/$id")
    }

    private fun cacheSizeBeforeMainUiAttachment(size: VideoSize): Pair<StreamInfo, PlayerUiList> {
        val info = streamInfo("one")
        val uis = PlayerUiList()
        `when`(player.UIs()).thenReturn(uis)
        `when`(engine.currentMediaItem).thenReturn(mediaItem(info))
        `when`(engine.videoSize).thenReturn(size)
        setField(MainPlayerUi::class.java, ui, "videoOrientationStreamKey", null)
        // The player receives the decoder event while no main UI is attached. The engine then
        // keeps that size; attachment and metadata must work without another decoder callback.
        player.onVideoSizeChanged(size)
        return info to uis
    }

    private fun streamInfo(id: String): StreamInfo = StreamInfo(0, id, "https://example.com/$id", id).apply {
        streamType = StreamType.VIDEO_STREAM
        uploaderName = "Uploader"
    }

    private fun mediaItem(info: StreamInfo): MediaItem = MediaItem.Builder()
        .setUri(mock(Uri::class.java))
        .setTag(StreamInfoTag.of(info))
        .build()

    private fun mockField(type: Class<*>, target: Any, name: String) {
        val field = type.getDeclaredField(name).apply { isAccessible = true }
        field.set(target, mock(field.type))
    }

    private fun setField(type: Class<*>, target: Any, name: String, value: Any?) {
        type.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
    }

    private fun getField(type: Class<*>, target: Any, name: String): Any? = type.getDeclaredField(name).apply { isAccessible = true }.get(target)
}
