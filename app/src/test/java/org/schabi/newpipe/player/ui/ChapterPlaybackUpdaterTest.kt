/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.media3.common.FlagSet
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.download.PreciseStreamSegment

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ChapterPlaybackUpdaterTest {
    @Test
    fun selectionAdvancesAtSubsecondBoundaryWithoutWaitingForProgressPoll() {
        val fixture = Fixture()
        fixture.start()
        idle(1249)
        assertEquals(listOf(0L), fixture.positions)
        idle(1)
        assertEquals(listOf(0L, 1250L), fixture.positions)
        idle(1750)
        assertEquals(3000L, fixture.positions.last())
        fixture.updater.stop()
    }

    @Test
    fun speedChangesAndSeeksRescheduleUsingTheCurrentPosition() {
        val fixture = Fixture()
        fixture.start()
        fixture.change(speed = 2f)
        idle(624)
        assertEquals(0L, fixture.positions.last())
        idle(1)
        assertEquals(1250L, fixture.positions.last())
        fixture.change(position = 2800)
        assertEquals(2800L, fixture.positions.last())
        idle(99)
        assertEquals(2800L, fixture.positions.last())
        idle(1)
        assertEquals(3000L, fixture.positions.last())
        fixture.updater.stop()
    }

    @Test
    fun pausedAndBufferingPlaybackDoNotKeepBoundaryCallbacksRunning() {
        val fixture = Fixture()
        fixture.start()
        idle(250)
        fixture.change(playing = false)
        val pausedCount = fixture.positions.size
        idle(5000)
        assertEquals(pausedCount, fixture.positions.size)
        fixture.change(playing = true)
        idle(1000)
        assertEquals(1250L, fixture.positions.last())
        fixture.updater.stop()
    }

    @Test
    fun stopAndLatePlayerEventsCannotRestartAnOldPanel() {
        val fixture = Fixture()
        fixture.start()
        val oldListener = fixture.listener
        fixture.updater.stop()
        verify(fixture.engine).removeListener(oldListener)
        oldListener.onEvents(fixture.engine, Fixture.events)
        idle(5000)
        assertEquals(listOf(0L), fixture.positions)
    }

    @Test
    fun hiddenPanelDoesNotSelectOrScheduleAnotherBoundary() {
        val fixture = Fixture()
        fixture.start()
        fixture.view.visibility = View.GONE
        idle(4000)
        assertEquals(listOf(0L), fixture.positions)
        fixture.view.visibility = View.VISIBLE
        fixture.start()
        assertEquals(fixture.engine.currentPosition, fixture.positions.last())
        fixture.updater.stop()
    }

    @Test
    fun closingThePanelFromSelectionCallbackInvalidatesThatUpdate() {
        val fixture = Fixture()
        fixture.afterPosition = { if (it == 1250L) fixture.updater.stop() }
        fixture.start()
        idle(5000)
        assertEquals(listOf(0L, 1250L), fixture.positions)
        assertTrue(fixture.positions.none { it >= 3000 })
    }

    private fun idle(milliseconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(milliseconds))

    private class Fixture {
        private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val view = View(activity).also { activity.setContentView(it) }
        val engine = mock(Player::class.java)
        lateinit var listener: Player.Listener
        val positions = mutableListOf<Long>()
        var afterPosition: (Long) -> Unit = {}
        val updater = ChapterPlaybackUpdater(view) {
            positions += it
            afterPosition(it)
        }
        private var basePosition = 0L
        private var baseTime = SystemClock.uptimeMillis()
        private var playing = true
        private var speed = 1f
        private val position get() = basePosition + if (playing) ((SystemClock.uptimeMillis() - baseTime) * speed).toLong() else 0L

        init {
            `when`(engine.currentPosition).thenAnswer { position }
            `when`(engine.isPlaying).thenAnswer { playing }
            `when`(engine.playbackParameters).thenAnswer { PlaybackParameters(speed) }
            doAnswer { invocation ->
                listener = invocation.getArgument(0)
                null
            }.`when`(engine).addListener(org.mockito.ArgumentMatchers.any(Player.Listener::class.java))
        }

        fun start() = updater.start(engine, listOf(PreciseStreamSegment("First", 0), PreciseStreamSegment("Second", 1250), PreciseStreamSegment("Third", 3000)))

        fun change(position: Long = this.position, playing: Boolean = this.playing, speed: Float = this.speed) {
            basePosition = position
            baseTime = SystemClock.uptimeMillis()
            this.playing = playing
            this.speed = speed
            listener.onEvents(engine, events)
        }

        companion object {
            val events = Player.Events(FlagSet.Builder().add(Player.EVENT_POSITION_DISCONTINUITY).build())
        }
    }
}
