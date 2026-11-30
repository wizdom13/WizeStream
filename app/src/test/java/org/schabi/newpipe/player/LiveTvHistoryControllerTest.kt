/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import android.app.Application
import io.reactivex.rxjava3.core.Maybe
import io.reactivex.rxjava3.disposables.CompositeDisposable
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.player.playqueue.PlayQueueItem

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LiveTvHistoryControllerTest {
    private val updates = CompositeDisposable()
    private val attempts = mutableListOf<Pair<PlayQueueItem, String>>()
    private val visits = mutableListOf<Pair<PlayQueueItem, String>>()
    private var profile = "first"
    private var enabled = true
    private val controller = LiveTvHistoryController(
        RuntimeEnvironment.getApplication(),
        updates,
        { profile }
    ) { item, profileId ->
        val visit = item to profileId
        attempts += visit
        if (enabled) {
            visits += visit
            Maybe.just(1L)
        } else {
            Maybe.empty()
        }
    }

    @After
    fun tearDown() {
        updates.dispose()
    }

    @Test
    fun openingOrBufferingAChannelDoesNotCountUntilItActuallyPlays() {
        val channel = channel()
        controller.onPlayback(channel, null, false)
        controller.onPlayback(channel, channel, false)
        assertTrue(visits.isEmpty())

        controller.onPlayback(channel, channel, true)
        assertEquals(listOf(channel to "first"), visits)
    }

    @Test
    fun repeatedEventsPauseBufferingAndEngineRecoveryDoNotAddVisits() {
        val channel = channel()
        controller.onPlayback(channel, channel, true)
        repeat(3) { controller.onPlayback(channel, channel, true) }
        controller.onPlayback(channel, channel, false)
        controller.onPlayback(channel, channel, true)
        controller.onPlayback(channel, null, false)
        controller.onPlayback(channel, null, true)
        controller.onPlayback(channel, channel, false)
        controller.onPlayback(channel, channel, true)
        assertEquals(listOf(channel to "first"), visits)
    }

    @Test
    fun staleLoadedChannelCannotRecordTheNewSelection() {
        val first = channel()
        val second = channel("second")
        controller.onPlayback(first, first, true)
        controller.onPlayback(second, first, true)
        controller.onPlayback(second, null, true)
        assertEquals(listOf(first to "first"), visits)

        controller.onPlayback(second, second, true)
        assertEquals(listOf(first to "first", second to "first"), visits)
    }

    @Test
    fun switchingAwayAndReturningCountsANewChannelVisit() {
        val first = channel()
        val second = channel("second")
        controller.onPlayback(first, first, true)
        controller.onPlayback(second, second, true)
        controller.onPlayback(first, first, true)
        assertEquals(listOf(first to "first", second to "first", first to "first"), visits)
    }

    @Test
    fun visitsStayWithTheirPlaybackProfile() {
        val channel = channel()
        controller.onPlayback(channel, channel, true)
        profile = "second"
        controller.onPlayback(channel, channel, true)
        controller.onPlayback(channel, channel, true)
        assertEquals(listOf(channel to "first", channel to "second"), visits)
    }

    @Test
    fun enablingHistoryCannotRetroactivelyAddAPrivateVisit() {
        val first = channel()
        enabled = false
        controller.onPlayback(first, first, true)
        enabled = true
        controller.onPlayback(first, first, false)
        controller.onPlayback(first, first, true)
        assertTrue(visits.isEmpty())
        assertEquals(listOf(first to "first"), attempts)

        val second = channel("second")
        controller.onPlayback(second, second, true)
        assertEquals(listOf(second to "first"), visits)
    }

    @Test
    fun nonTvSourcesDoNotRecordAndEndThePreviousTvVisit() {
        val tv = channel()
        val radio = PlayQueueItem.radioStation("Radio", "https://example.org/radio", null, false, null)
        controller.onPlayback(radio, radio, true)
        controller.onPlayback(null, null, true)
        assertTrue(attempts.isEmpty())

        controller.onPlayback(tv, tv, true)
        controller.onPlayback(radio, radio, true)
        controller.onPlayback(tv, tv, true)
        assertEquals(listOf(tv to "first", tv to "first"), visits)
    }

    @Test
    fun reopeningTheSameUrlOrClearingTheSessionAllowsANewVisit() {
        val first = channel()
        val reopened = channel()
        controller.onPlayback(first, first, true)
        controller.onPlayback(reopened, reopened, true)
        controller.clear()
        controller.onPlayback(reopened, reopened, true)
        assertEquals(listOf(first to "first", reopened to "first", reopened to "first"), visits)
    }

    private fun channel(id: String = "news"): PlayQueueItem = PlayQueueItem.liveTv(
        id,
        "https://example.org/$id.m3u8",
        "News",
        "application/x-mpegURL",
        "https://example.org/logo.png"
    )
}
