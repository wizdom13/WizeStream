/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasession

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.AdditionalAnswers.delegatesTo
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.framework
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.player.Player as WizePlayer
import org.schabi.newpipe.player.PlayerService
import org.schabi.newpipe.player.notification.NotificationConstants
import org.schabi.newpipe.player.ui.PlayerUiList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class NotificationSeekbarSessionTest {
    @After
    fun clearMocks() = framework().clearInlineMocks()

    @Test
    fun resolvedMetadataPreservesLocalAndOnlineAudioTimelineDurationPositionAndCommands() {
        Source().use { source ->
            MetadataSessionPlayer(source) { base -> base.buildUpon().setTitle("Resolved title").setDurationMs(999_000).build() }.use { wrapper ->
                for (index in 0..1) {
                    wrapper.seekTo(index, 12_345)
                    drain()
                    val expectedDuration = if (index == 0) 60_000L else 90_000L
                    assertEquals(expectedDuration, wrapper.duration)
                    assertEquals(12_345L, wrapper.currentPosition)
                    assertEquals(source.currentTimeline, wrapper.currentTimeline)
                    assertEquals(source.availableCommands, wrapper.availableCommands)
                    assertTrue(wrapper.isCurrentMediaItemSeekable)
                    assertEquals("Resolved title", wrapper.mediaMetadata.title)
                    assertEquals(999_000L, wrapper.mediaMetadata.durationMs)
                    val window = wrapper.currentTimeline.getWindow(index, Timeline.Window())
                    assertEquals(expectedDuration, window.durationMs)
                    assertSame(source.currentMediaItem, wrapper.currentMediaItem)
                }
            }
        }
    }

    @Test
    fun connectedMedia3ControllerReceivesTheSeekbarContractAndRoutesAZeroSeek() {
        Source().use { source ->
            var manualSeeks = 0
            MetadataSessionPlayer(ManualSeekSessionPlayer(source) { manualSeeks++ }) { it }.use { wrapper ->
                val session = MediaSession.Builder(RuntimeEnvironment.getApplication(), wrapper)
                    .setId("notification-seekbar-contract").build()
                var controller: MediaController? = null
                val connection = MediaController.Builder(RuntimeEnvironment.getApplication(), session.token).buildAsync()
                try {
                    drain()
                    assertTrue("The local Media3 connection must finish without advancing a timer", connection.isDone)
                    controller = connection.get()
                    assertEquals(60_000L, controller.duration)
                    assertEquals(12_345L, controller.currentPosition)
                    assertEquals(2, controller.currentTimeline.windowCount)
                    assertTrue(controller.isCurrentMediaItemSeekable)
                    assertTrue(controller.isCommandAvailable(Player.COMMAND_GET_CURRENT_MEDIA_ITEM))
                    assertTrue(controller.isCommandAvailable(Player.COMMAND_GET_TIMELINE))
                    assertTrue(controller.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))

                    controller.seekTo(0)
                    drain()
                    assertEquals(listOf(0L), source.seeks)
                    assertEquals(1, manualSeeks)
                    assertEquals(0L, controller.currentPosition)
                    source.liveWindow(seekable = false, durationMs = C.TIME_UNSET)
                    drain()
                    assertFalse(controller.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
                    source.liveWindow(seekable = true, durationMs = 120_000)
                    drain()
                    assertTrue(controller.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
                    assertEquals(120_000L, controller.duration)
                    source.liveWindow(seekable = false, durationMs = C.TIME_UNSET)
                    drain()
                    assertFalse(controller.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
                    assertFalse(controller.isCurrentMediaItemSeekable)
                } finally {
                    controller?.release()
                    if (controller == null) connection.cancel(true)
                    session.release()
                    drain()
                }
            }
        }
    }

    @Test
    fun liveSeekabilityAndDurationUpdatesReachTheWrapperWithoutInventingAnArchive() {
        Source().use { source ->
            MetadataSessionPlayer(source) { it }.use { wrapper ->
                assertTrue(wrapper.isCurrentMediaItemSeekable)
                val changedCommands = mutableListOf<Player.Commands>()
                val changedTimelines = mutableListOf<Timeline>()
                wrapper.addListener(object : Player.Listener {
                    override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
                        changedCommands.add(availableCommands)
                    }

                    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                        changedTimelines.add(timeline)
                    }
                })
                source.liveWindow(seekable = false, durationMs = C.TIME_UNSET)
                drain()
                assertTrue(wrapper.isCurrentMediaItemLive)
                assertFalse(wrapper.isCurrentMediaItemSeekable)
                assertEquals(C.TIME_UNSET, wrapper.duration)
                assertFalse(wrapper.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
                assertFalse(wrapper.isCommandAvailable(Player.COMMAND_SEEK_BACK))
                assertFalse(wrapper.isCommandAvailable(Player.COMMAND_SEEK_FORWARD))

                source.liveWindow(seekable = true, durationMs = 120_000)
                drain()
                assertTrue(wrapper.isCurrentMediaItemLive)
                assertTrue(wrapper.isCurrentMediaItemSeekable)
                assertEquals(120_000L, wrapper.duration)
                assertTrue(wrapper.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
                assertEquals(listOf(false, true), changedCommands.map { it.contains(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) })
                assertEquals(2, changedTimelines.size)
            }
        }
    }

    @Test
    @Config(sdk = [35])
    fun notificationControllerGainsSeekPermissionWhenTheTimelineBecomesSeekable() {
        Source().use { source ->
            source.liveWindow(seekable = false, durationMs = C.TIME_UNSET)
            val context = RuntimeEnvironment.getApplication()
            val engine = mock(ExoPlayer::class.java, delegatesTo<Any?>(source))
            doReturn(null).`when`(engine).playerError
            val service = mock(PlayerService::class.java)
            val player = mock(WizePlayer::class.java)
            `when`(player.context).thenReturn(context)
            `when`(player.prefs).thenReturn(context.getSharedPreferences("seekbar-notification", Context.MODE_PRIVATE))
            `when`(player.getExoPlayer()).thenReturn(engine)
            `when`(player.service).thenReturn(service)
            `when`(player.UIs()).thenReturn(PlayerUiList())
            `when`(player.resolvedMediaMetadata(any() ?: MediaMetadata.EMPTY)).thenAnswer { it.getArgument(0) }
            val browser = Source()
            val session = MediaLibrarySession.Builder(context, browser, object : MediaLibrarySession.Callback {})
                .setId("notification-seekbar-permissions").build()
            val ui = MediaSessionPlayerUi(player, session, browser)
            var controller: MediaController? = null
            var connection: ListenableFuture<MediaController>? = null
            try {
                ui.initPlayer()
                connection = MediaController.Builder(context, session.token).setConnectionHints(
                    Bundle().apply { putBoolean(MediaController.KEY_MEDIA_NOTIFICATION_CONTROLLER_FLAG, true) }
                ).buildAsync()
                drain()
                assertTrue(connection.isDone)
                controller = connection.get()
                // PlayerService forwards this real controller's post-connect callback to the UI.
                ui.onMediaSessionControllerConnected(requireNotNull(session.mediaNotificationControllerInfo))
                drain()
                val configuredButtons = controller.mediaButtonPreferences
                assertEquals(
                    listOf(NotificationConstants.ACTION_REPEAT, NotificationConstants.ACTION_CLOSE),
                    configuredButtons.map { it.sessionCommand?.customAction }
                )
                assertFalse(controller.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
                source.liveWindow(seekable = true, durationMs = 120_000)
                drain()
                assertTrue(session.player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
                assertTrue("A later seekable timeline must reach the already connected notification controller", controller.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
                assertEquals(120_000L, controller.duration)
                assertEquals(configuredButtons, controller.mediaButtonPreferences)
                source.liveWindow(seekable = false, durationMs = C.TIME_UNSET)
                drain()
                assertFalse(controller.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
                assertEquals(C.TIME_UNSET, controller.duration)
                assertEquals(configuredButtons, controller.mediaButtonPreferences)
            } finally {
                controller?.release()
                if (controller == null) connection?.cancel(true)
                ui.destroyPlayer()
                session.release()
                browser.close()
                drain()
            }
        }
    }

    @Test
    fun queueChangesAndRepeatModesDoNotReuseThePreviousItemsPositionOrDuration() {
        Source().use { source ->
            MetadataSessionPlayer(source) { it }.use { wrapper ->
                for (repeatMode in listOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ONE, Player.REPEAT_MODE_ALL)) {
                    wrapper.repeatMode = repeatMode
                    wrapper.seekTo(1, 30_000)
                    drain()
                    assertEquals(repeatMode, wrapper.repeatMode)
                    assertEquals("online-audio", wrapper.currentMediaItem?.mediaId)
                    assertEquals(90_000L, wrapper.duration)
                    assertEquals(30_000L, wrapper.currentPosition)
                    wrapper.seekTo(0, 0)
                    drain()
                    assertEquals("local-audio", wrapper.currentMediaItem?.mediaId)
                    assertEquals(60_000L, wrapper.duration)
                    assertEquals(0L, wrapper.currentPosition)
                }
            }
        }
    }

    @Test
    fun metadataRefreshKeepsCurrentProgressAndDoesNotGrantMissingSeekCommands() {
        Source().use { source ->
            var title = "First title"
            MetadataSessionPlayer(source) { it.buildUpon().setTitle(title).build() }.use { wrapper ->
                source.liveWindow(seekable = false, durationMs = C.TIME_UNSET)
                drain()
                title = "Updated live title"
                wrapper.refreshMetadata()
                drain()
                assertEquals(title, wrapper.mediaMetadata.title)
                assertEquals(12_345L, wrapper.currentPosition)
                assertEquals(C.TIME_UNSET, wrapper.duration)
                assertFalse(wrapper.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
                assertTrue(source.seeks.isEmpty())
            }
        }
    }

    private class Source : SimpleBasePlayer(Looper.getMainLooper()), AutoCloseable {
        val seeks = mutableListOf<Long>()
        private val items = listOf(
            item("local-audio", "content://media/external/audio/media/7", 60_000),
            item("online-audio", "https://media.example/audio.m4a", 90_000)
        )
        private var state = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(items)
            .setCurrentMediaItemIndex(0)
            .setPlaybackState(Player.STATE_READY)
            .setContentPositionMs(12_345)
            .build()

        override fun getState() = state

        fun liveWindow(seekable: Boolean, durationMs: Long) {
            val commands = Player.Commands.Builder().addAllCommands().apply {
                if (!seekable) removeAll(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD)
            }.build()
            val live = MediaItemData.Builder("live-audio")
                .setMediaItem(MediaItem.Builder().setMediaId("live-audio").setUri("https://media.example/live.m3u8").build())
                .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().build())
                .setIsDynamic(true)
                .setIsSeekable(seekable)
                .setDurationUs(if (durationMs == C.TIME_UNSET) C.TIME_UNSET else durationMs * 1_000)
                .build()
            state = state.buildUpon().setAvailableCommands(commands).setPlaylist(listOf(live)).setCurrentMediaItemIndex(0).build()
            invalidateState()
        }

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            val position = if (positionMs == C.TIME_UNSET) 0 else positionMs
            seeks.add(position)
            state = state.buildUpon().setCurrentMediaItemIndex(mediaItemIndex).setContentPositionMs(position).build()
            return Futures.immediateVoidFuture()
        }

        override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
            state = state.buildUpon().setRepeatMode(repeatMode).build()
            return Futures.immediateVoidFuture()
        }

        override fun close() = release()

        override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()

        private fun item(id: String, uri: String, durationMs: Long): MediaItemData = MediaItemData.Builder(id)
            .setMediaItem(MediaItem.Builder().setMediaId(id).setUri(uri).setMediaMetadata(MediaMetadata.Builder().setTitle(id).build()).build())
            .setDurationUs(durationMs * 1_000)
            .setIsSeekable(true)
            .build()
    }

    private fun drain() = shadowOf(Looper.getMainLooper()).idle()
}
