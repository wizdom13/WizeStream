/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.app.Application
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.exoplayer.ExoPlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.AdditionalAnswers.delegatesTo
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.framework
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.database.stream.model.LiveResumeEntity
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.history.LiveResumeRepository
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.mediasession.ManualSeekSessionPlayer
import org.schabi.newpipe.player.mediasession.MetadataSessionPlayer
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PlayerLiveResumeSessionTest {
    @After
    fun cleanup() {
        framework().clearInlineMocks()
    }

    @Test
    fun sessionSeeksKeepOwnershipWhenThePendingCheckpointBecomesReady() {
        val commands = listOf<Pair<String, (Media3Player) -> Unit>>(
            "current position" to { it.seekTo(20_000) },
            "zero position" to { it.seekTo(0) },
            "unset position" to { it.seekTo(C.TIME_UNSET) },
            "indexed position" to { it.seekTo(0, 20_000) },
            "indexed zero" to { it.seekTo(0, 0) },
            "indexed unset" to { it.seekTo(0, C.TIME_UNSET) },
            "default position" to { it.seekToDefaultPosition() },
            "indexed default" to { it.seekToDefaultPosition(0) },
            "back" to { it.seekBack() },
            "forward" to { it.seekForward() }
        )
        commands.forEach { (name, command) ->
            val fixture = Fixture()
            fixture.session().use { session ->
                command(session)
                assertTrue("$name must reach the source", fixture.source.seeks.isNotEmpty())
                val chosenPosition = fixture.source.currentPosition
                val seeksBeforeRestore = fixture.source.seeks.toList()

                fixture.controller.update()

                assertEquals("$name must supersede the stored position", chosenPosition, fixture.source.currentPosition)
                assertEquals("$name must prevent a second seek", seeksBeforeRestore, fixture.source.seeks)
            }
        }
    }

    @Test
    fun initialEngineSynchronizationDoesNotCancelThePendingCheckpoint() {
        val fixture = Fixture()
        fixture.session().use {
            // Queue synchronization talks directly to the engine, outside the session wrapper.
            fixture.engine.seekToDefaultPosition()
            fixture.controller.update()

            assertEquals(30_000L, fixture.source.currentPosition)
            assertEquals(2, fixture.source.seeks.size)
        }
    }

    @Test
    fun pausingThroughTheSessionPreservesThePendingCheckpoint() {
        val fixture = Fixture()
        fixture.session().use { session ->
            session.pause()
            fixture.controller.update()

            assertEquals(30_000L, fixture.source.currentPosition)
            assertEquals(1, fixture.source.seeks.size)
        }
    }

    private class Fixture {
        private val context = RuntimeEnvironment.getApplication()
        private val item = PlayQueueItem(
            StreamInfo(0, "live", "https://example.org/live", "Live").apply {
                streamType = StreamType.LIVE_STREAM
                duration = -1
            }
        )
        private val queue = LocalMediaPlayQueue(listOf(item), 0)
        private val tag = mock(MediaItemTag::class.java).also {
            `when`(it.serviceId).thenReturn(item.serviceId)
            `when`(it.streamUrl).thenReturn(item.url)
        }
        val source = LiveSource(MediaItem.fromUri(item.url).buildUpon().setTag(tag).build())
        val engine = mock(ExoPlayer::class.java, delegatesTo<Any?>(source)).also {
            // ExoPlayer narrows this return type beyond SimpleBasePlayer's PlaybackException.
            doReturn(null).`when`(it).playerError
        }
        private val player = mock(Player::class.java).also {
            `when`(it.context).thenReturn(context)
            `when`(it.playQueue).thenReturn(queue)
            `when`(it.currentItem).thenReturn(item)
            `when`(it.getExoPlayer()).thenReturn(engine)
        }
        val controller = PlayerLiveResumeController(player, mock(LiveResumeRepository::class.java))

        init {
            val profile = ProfileManager.getActiveProfileId(context)
            controller.beginQueue(queue)
            controller.prepare(
                queue,
                PlaybackResumeState.Live(
                    LiveResumeEntity(profile, 1, BROADCAST_START, BROADCAST_START + 530_000, BROADCAST_START + 600_000),
                    LiveResumeRepository.generation(profile)
                )
            )
        }

        fun session() = MetadataSessionPlayer(
            ManualSeekSessionPlayer(engine, Runnable { controller.cancelPending() })
        ) { it }
    }

    private class LiveSource(mediaItem: MediaItem) : SimpleBasePlayer(Looper.getMainLooper()) {
        val seeks = mutableListOf<Long>()
        private var sourceState = State.Builder()
            .setAvailableCommands(Media3Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(
                listOf(
                    MediaItemData.Builder("live")
                        .setMediaItem(mediaItem)
                        .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().build())
                        .setIsDynamic(true)
                        .setIsSeekable(true)
                        .setPresentationStartTimeMs(BROADCAST_START)
                        .setWindowStartTimeMs(BROADCAST_START + 500_000)
                        .setDefaultPositionUs(100_000_000)
                        .setDurationUs(120_000_000)
                        .build()
                )
            )
            .setCurrentMediaItemIndex(0)
            .setPlaybackState(Media3Player.STATE_READY)
            .setContentPositionMs(10_000)
            .build()

        override fun getState() = sourceState

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            val position = if (positionMs == C.TIME_UNSET) 100_000 else positionMs
            seeks.add(position)
            sourceState = sourceState.buildUpon().setContentPositionMs(position).build()
            return Futures.immediateVoidFuture()
        }

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            sourceState = sourceState.buildUpon()
                .setPlayWhenReady(playWhenReady, Media3Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .build()
            return Futures.immediateVoidFuture()
        }
    }

    companion object {
        private const val BROADCAST_START = 1_800_000_000_000L
    }
}
