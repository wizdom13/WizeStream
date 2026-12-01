/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player

import android.app.Application
import android.content.Intent
import androidx.media3.common.Player as Media3Player
import androidx.media3.exoplayer.ExoPlayer
import io.reactivex.rxjava3.android.plugins.RxAndroidPlugins
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.functions.Action
import io.reactivex.rxjava3.functions.Consumer
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.subjects.SingleSubject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.framework
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.recovery.QueueRecovery
import org.schabi.newpipe.player.resolver.VideoPlaybackResolver
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.SerializedCache

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PlaybackResumeControllerTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val player = mock(Player::class.java, RETURNS_DEEP_STUBS)
    private val engine = mock(ExoPlayer::class.java)
    private val history = mock(PlayerHistoryController::class.java)
    private val requests = CompositeDisposable()
    private val restores = mutableListOf<HistoryRequest>()
    private val starts = mutableListOf<Pair<PlayQueue, Boolean>>()
    private val timestamp = SingleSubject.create<OfflineTimestampTarget>()
    private var currentQueue: PlayQueue? = null
    private var onRestore: ((HistoryRequest) -> Unit)? = null
    private var onStart: (() -> Unit)? = null
    private lateinit var controller: PlayerIntentController

    @Before fun setup() {
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        RxAndroidPlugins.setMainThreadSchedulerHandler { Schedulers.trampoline() }
        `when`(player.playQueue).thenAnswer { currentQueue }
        `when`(player.currentItem).thenAnswer { currentQueue?.item }
        `when`(player.playerType).thenReturn(PlayerType.MAIN)
        `when`(player.exoPlayer).thenReturn(engine)
        `when`(player.exoPlayerIsNull()).thenAnswer { currentQueue == null }
        `when`(engine.playbackState).thenReturn(Media3Player.STATE_READY)
        doAnswer {
            currentQueue = it.getArgument(0)
            starts += currentQueue!! to it.getArgument<Boolean>(1)
            onStart?.invoke()
            null
        }.`when`(player).initPlayback(any(PlayQueue::class.java) ?: queue("unused"), anyBoolean())
        doAnswer {
            val request = HistoryRequest(it.getArgument(0), it.getArgument(1), it.getArgument(2), it.getArgument(3))
            restores += request
            onRestore?.invoke(request)
            request.disposable
        }.`when`(history).restoreStreamState(
            any() ?: item("unused"),
            any() ?: Consumer<PlaybackResumeState> {},
            any() ?: Consumer<Throwable> {},
            any() ?: Action {}
        )
        controller = PlayerIntentController(
            player,
            context,
            history,
            mock(PlayerPresentationController::class.java),
            mock(PopupPlayerReturnState::class.java),
            mock(VideoPlaybackResolver::class.java),
            requests
        ) { _, _ -> timestamp }
    }

    @After fun cleanup() {
        requests.dispose()
        SerializedCache.getInstance().clear()
        RxJavaPlugins.reset()
        RxAndroidPlugins.reset()
        framework().clearInlineMocks()
    }

    @Test fun currentResumeRestoresPositionAndHonorsPausedPlayback() {
        controller.handle(intent(queue("resume"), resume = true).putExtra(Player.PLAY_WHEN_READY, false))
        assertTrue(starts.isEmpty())
        restores.single().success.accept(PlaybackResumeState.OnDemand(StreamStateEntity(1, 25_000)))
        assertEquals(25_000L, currentQueue!!.item!!.recoveryPosition)
        assertEquals(false, starts.single().second)
    }

    @Test fun finishedHistoryStartsFromTheBeginning() {
        controller.handle(intent(queue("finished"), resume = true))
        restores.single().success.accept(PlaybackResumeState.OnDemand(StreamStateEntity(1, 599_000)))
        assertEquals(PlayQueueItem.RECOVERY_UNSET, currentQueue!!.item!!.recoveryPosition)
        assertEquals(1, starts.size)
    }

    @Test fun missingOrFailedHistoryStillStartsTheCurrentRequest() {
        listOf(Completion.EMPTY, Completion.ERROR).forEach { completion ->
            controller.handle(intent(queue(completion.name), resume = true))
            restores.last().finish(completion)
            assertEquals(completion.name, currentQueue!!.item!!.title)
        }
        assertEquals(2, starts.size)
    }

    @Test fun olderSuccessErrorAndEmptyCallbacksCannotReplaceTheLatestResume() {
        Completion.entries.forEach { completion ->
            controller.handle(intent(queue("old-$completion"), resume = true))
            val old = restores.last()
            controller.handle(intent(queue("latest-$completion"), resume = true))
            val latest = restores.last()
            assertTrue(old.disposable.isDisposed)
            latest.success.accept(PlaybackResumeState.OnDemand(StreamStateEntity(1, 45_000)))
            val selected = currentQueue
            old.finish(completion)
            assertSame(selected, currentQueue)
            assertEquals(45_000L, selected!!.item!!.recoveryPosition)
            assertEquals(PlayQueueItem.RECOVERY_UNSET, old.item.recoveryPosition)
        }
        assertEquals(3, starts.size)
    }

    @Test fun immediatePlaybackAndQueueRecoverySupersedePendingHistory() {
        listOf(false, true).forEach { recovering ->
            controller.handle(intent(queue("old-$recovering"), resume = true))
            val old = restores.last()
            val next = queue("next-$recovering").apply { setRecovery(0, 90_000) }
            controller.handle(intent(next).putExtra(QueueRecovery.RESTORE_EXTRA, recovering))
            val selected = currentQueue
            Completion.entries.forEach(old::finish)
            assertTrue(old.disposable.isDisposed)
            assertSame(selected, currentQueue)
            assertEquals(90_000L, selected!!.item!!.recoveryPosition)
        }
        assertEquals(2, starts.size)
    }

    @Test fun reselectingTheCurrentQueueCancelsThePendingReplacementWithoutRebuilding() {
        currentQueue = queue("playing")
        val playing = currentQueue
        controller.handle(intent(queue("pending"), resume = true))
        controller.handle(intent(queue("playing")))
        restores.single().finish(Completion.EMPTY)
        assertSame(playing, currentQueue)
        assertTrue(starts.isEmpty())
        verify(engine).playWhenReady = true
    }

    @Test fun explicitSeekInTheCurrentItemCancelsThePendingReplacement() {
        currentQueue = queue("playing")
        val playing = currentQueue
        controller.handle(intent(queue("pending"), resume = true))
        controller.handle(intent(queue("playing").apply { setRecovery(0, 12_500) }))
        restores.single().finish(Completion.SUCCESS)
        assertSame(playing, currentQueue)
        assertTrue(starts.isEmpty())
        verify(engine).seekTo(0, 12_500)
    }

    @Test fun queueEditsCannotBeDiscardedByAnOlderResume() {
        listOf(PlayerIntentType.Enqueue, PlayerIntentType.EnqueueNext).forEach { type ->
            currentQueue = LocalMediaPlayQueue(listOf(item("playing"), item("last")), 0)
            val playing = currentQueue
            controller.handle(intent(queue("pending-$type"), resume = true))
            controller.handle(intent(queue("added"), type = type))
            restores.last().finish(Completion.EMPTY)
            assertSame(playing, currentQueue)
            val expected = if (type == PlayerIntentType.Enqueue) listOf("playing", "last", "added") else listOf("playing", "added", "last")
            assertEquals(expected, currentQueue!!.streams.map { it.title })
        }
        assertTrue(starts.isEmpty())
    }

    @Test fun timestampSupersedesPendingHistoryBeforeItsMetadataArrives() {
        currentQueue = queue("playing")
        val playing = currentQueue
        controller.handle(intent(queue("pending"), resume = true))
        val selected = currentQueue!!.item!!
        val data = TimestampChangeData(PlayQueueItem.LOCAL_SERVICE_ID, selected.url, 12, selected.url, "identity", positionMillis = 12_500)
        controller.handle(Intent().putExtra(Player.PLAYER_INTENT_TYPE, PlayerIntentType.TimestampChange).putExtra(Player.PLAYER_INTENT_DATA, data))
        restores.single().finish(Completion.EMPTY)
        assertTrue(restores.single().disposable.isDisposed)
        assertTrue(starts.isEmpty())
        timestamp.onSuccess(OfflineTimestampTarget(selected, true))
        assertSame(playing, currentQueue)
        verify(engine).seekTo(0, 12_500)
    }

    @Test fun recognizedIntentWithoutACachedQueueStillCancelsTheOlderResume() {
        controller.handle(intent(queue("pending"), resume = true))
        controller.handle(Intent().putExtra(Player.PLAYER_INTENT_TYPE, PlayerIntentType.AllOthers).putExtra(Player.PLAYER_TYPE, PlayerType.MAIN))
        restores.single().finish(Completion.EMPTY)
        assertTrue(restores.single().disposable.isDisposed)
        assertTrue(starts.isEmpty())
    }

    @Test fun unrelatedIntentDoesNotCancelAValidResume() {
        controller.handle(intent(queue("pending"), resume = true))
        controller.handle(Intent())
        assertFalse(restores.single().disposable.isDisposed)
        restores.single().finish(Completion.EMPTY)
        assertEquals("pending", currentQueue!!.item!!.title)
    }

    @Test fun profileChangePreventsAnyOldHistoryResultFromStartingPlayback() {
        val originalProfile = ProfileManager.getActiveProfileId(context)
        val other = requireNotNull(ProfileManager.createProfile(context, "Other viewer"))
        Completion.entries.forEach { completion ->
            assertTrue(ProfileManager.setActiveProfile(context, originalProfile))
            controller.handle(intent(queue("pending-$completion"), resume = true))
            assertTrue(ProfileManager.setActiveProfile(context, other.id))
            restores.last().finish(completion)
        }
        assertTrue(starts.isEmpty())
    }

    @Test fun teardownDisposesTheLookupAndRejectsAnyQueuedCallback() {
        controller.handle(intent(queue("pending"), resume = true))
        requests.clear()
        assertTrue(restores.single().disposable.isDisposed)
        Completion.entries.forEach(restores.single()::finish)
        assertTrue(starts.isEmpty())
    }

    @Test fun synchronousCompletionCannotOverwriteANewerReentrantLookup() {
        onRestore = { request -> if (request.item.title == "first") request.finish(Completion.EMPTY) }
        onStart = {
            onStart = null
            controller.handle(intent(queue("latest"), resume = true))
        }
        controller.handle(intent(queue("first"), resume = true))
        assertTrue(restores.first().disposable.isDisposed)
        assertFalse(restores.last().disposable.isDisposed)
        restores.last().finish(Completion.EMPTY)
        assertEquals(listOf("first", "latest"), starts.map { it.first.item!!.title })
    }

    private fun intent(queue: PlayQueue, resume: Boolean = false, type: PlayerIntentType = PlayerIntentType.AllOthers) = Intent().putExtra(Player.PLAYER_INTENT_TYPE, type)
        .putExtra(Player.PLAYER_TYPE, PlayerType.MAIN)
        .putExtra(Player.PLAY_QUEUE_KEY, requireNotNull(SerializedCache.getInstance().put(queue, PlayQueue::class.java)))
        .putExtra(Player.RESUME_PLAYBACK, resume)

    private fun queue(title: String) = LocalMediaPlayQueue(listOf(item(title)), 0)
    private fun item(title: String) = PlayQueueItem.localMedia(title, "file:///$title.mp4", 600, null, null, null, "video/mp4", -1, true, null)

    private enum class Completion { SUCCESS, ERROR, EMPTY }

    /** Deliver callbacks even after disposal to model a result already queued for the UI thread. */
    private class HistoryRequest(
        val item: PlayQueueItem,
        val success: Consumer<PlaybackResumeState>,
        val error: Consumer<Throwable>,
        val empty: Action,
        val disposable: Disposable = Disposable.empty()
    ) {
        fun finish(completion: Completion) = when (completion) {
            Completion.SUCCESS -> success.accept(PlaybackResumeState.OnDemand(StreamStateEntity(1, 25_000)))
            Completion.ERROR -> error.accept(IllegalStateException("History unavailable"))
            Completion.EMPTY -> empty.run()
        }
    }
}
