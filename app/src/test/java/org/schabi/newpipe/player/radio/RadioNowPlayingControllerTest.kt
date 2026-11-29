/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.radio

import android.app.Application
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.local.radio.RadioSongHistoryStore
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.playqueue.SinglePlayQueue
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RadioNowPlayingControllerTest {
    @Test
    fun realAnalyticsCallbackPublishesTrackEvenWhenHistoryIsDisabledOrIncognitoIsEnabled() {
        Fixture().use { fixture ->
            val preferences = fixture.preferences
            preferences.edit().putBoolean(fixture.context.getString(R.string.enable_watch_history_key), false).commit()
            assertFalse(RadioSongHistoryStore(fixture.context).enabled())
            fixture.emit(song("Shown with history off"))
            assertEquals("Shown with history off", fixture.controller.updates.value?.track?.title)
            assertSame(fixture.station, fixture.controller.updates.value?.station)
            val publications = fixture.publications
            fixture.emit(song("Shown with history off"))
            assertEquals(publications, fixture.publications)

            preferences.edit().putBoolean(fixture.context.getString(R.string.enable_watch_history_key), true)
                .putBoolean(IncognitoMode.KEY, true).commit()
            assertFalse(RadioSongHistoryStore(fixture.context).enabled())
            fixture.emit(song("Shown while incognito"))
            assertEquals("Shown while incognito", fixture.controller.updates.value?.track?.title)
            assertEquals("Station", fixture.station.title)
            assertEquals("https://streams.example/radio", fixture.station.url)
            fixture.assertNoPlaybackMutations()
        }
    }

    @Test
    fun sourceTimelineRejectsLateMetadataFromThePreviousOccurrenceOfTheSameStationUrl() {
        Fixture().use { fixture ->
            fixture.emit(song("First occurrence"))
            val originalSource = fixture.source
            val duplicate = station()
            fixture.queue.append(listOf(duplicate))
            fixture.queue.index = 1
            shadowOf(Looper.getMainLooper()).idle()
            assertSame(duplicate, fixture.controller.updates.value?.station)
            assertNull(fixture.controller.updates.value?.track)
            fixture.emit(song("Arrived before the engine switched"), originalSource)
            assertNull(fixture.controller.updates.value?.track)

            fixture.source = LocalMediaItemTag.of(duplicate).asMediaItem()
            fixture.controller.synchronize()
            // currentTimeline identifies the new occurrence, while the packet's own timeline
            // still identifies the old one. Only the packet's source may authorize its metadata.
            fixture.emit(song("Late old packet"), originalSource)
            assertNull(fixture.controller.updates.value?.track)
            fixture.emit(song("Second occurrence"))
            assertEquals("Second occurrence", fixture.controller.updates.value?.track?.title)
            assertEquals("Station", duplicate.title)
            fixture.assertNoPlaybackMutations()
        }
    }

    @Test
    fun reconnectingTheSameQueueItemRejectsOldSourceIdsAndDetachedEngineCallbacks() {
        Fixture().use { fixture ->
            fixture.emit(song("Before reconnect"))
            val oldSource = fixture.source
            fixture.source = LocalMediaItemTag.of(fixture.station).asMediaItem()
            fixture.controller.synchronize()
            assertNull(fixture.controller.updates.value?.track)
            fixture.emit(song("Old connection"), oldSource)
            assertNull(fixture.controller.updates.value?.track)
            fixture.emit(song("New connection"))
            assertEquals("New connection", fixture.controller.updates.value?.track?.title)
            fixture.emit(song("Missing event window"), null)
            fixture.emit(song("Out of bounds event window"), windowIndex = 1)
            assertEquals("New connection", fixture.controller.updates.value?.track?.title)

            val oldEngine = fixture.engine
            val oldListener = fixture.listener
            fixture.attachNewEngine()
            verify(oldEngine).removeAnalyticsListener(oldListener)
            oldListener.onMetadata(fixture.event(fixture.source), song("Detached engine"))
            assertNull(fixture.controller.updates.value?.track)
            fixture.emit(song("Replacement engine"))
            assertEquals("Replacement engine", fixture.controller.updates.value?.track?.title)
        }
    }

    @Test
    fun newQueueAndProfileNeverExposeThePreviousProfilesSong() {
        Fixture().use { fixture ->
            fixture.emit(song("Private to first profile"))
            val oldSource = fixture.source
            val oldQueue = fixture.queue
            requireNotNull(ProfileManager.createProfile(fixture.context, "Second profile"))
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(fixture.controller.updates.value)
            assertNull(fixture.controller.currentSnapshot()?.track)
            assertEquals("Station", fixture.controller.presentation(LocalMediaItemTag.of(fixture.station))?.title)
            fixture.emit(song("Late first-profile packet"), oldSource)
            assertNull(fixture.controller.updates.value)

            val nextStation = station()
            val nextQueue = SinglePlayQueue(nextStation).also { it.init() }
            fixture.queue = nextQueue
            fixture.controller.bindQueue(nextQueue)
            fixture.source = LocalMediaItemTag.of(nextStation).asMediaItem()
            fixture.controller.synchronize()
            fixture.emit(song("Late old queue packet"), oldSource)
            assertNull(fixture.controller.updates.value?.track)
            fixture.emit(song("Second-profile song"))
            oldQueue.append(listOf(station()))
            oldQueue.index = 1
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("Second-profile song", fixture.controller.updates.value?.track?.title)
            assertSame(nextStation, fixture.controller.updates.value?.station)
            oldQueue.dispose()
        }
    }

    @Test
    fun rebindingAnOldProfilesDescriptorDoesNotAuthorizeItsMetadataInTheNewProfile() {
        Fixture().use { fixture ->
            val oldProfile = ProfileManager.getActiveProfileId(fixture.context)
            fixture.station.directStreamDescriptor = DirectStreamDescriptor(oldProfile, DirectStreamDescriptor.Source.CUSTOM)
            fixture.emit(song("First profile song"))
            val newProfile = requireNotNull(ProfileManager.createProfile(fixture.context, "New owner"))
            shadowOf(Looper.getMainLooper()).idle()
            val previousQueue = fixture.queue
            fixture.queue = SinglePlayQueue(fixture.station).also { it.init() }
            fixture.controller.bindQueue(fixture.queue)
            fixture.source = LocalMediaItemTag.of(fixture.station).asMediaItem()
            fixture.controller.synchronize()
            fixture.emit(song("Old descriptor in newly bound queue"))
            assertNull(fixture.controller.updates.value)
            assertNull(fixture.controller.currentSnapshot()?.track)
            previousQueue.dispose()

            val currentStation = station().apply {
                directStreamDescriptor = DirectStreamDescriptor(newProfile.id, DirectStreamDescriptor.Source.CUSTOM)
            }
            val rejectedQueue = fixture.queue
            fixture.queue = SinglePlayQueue(currentStation).also { it.init() }
            fixture.controller.bindQueue(fixture.queue)
            fixture.source = LocalMediaItemTag.of(currentStation).asMediaItem()
            fixture.controller.synchronize()
            fixture.emit(song("Current profile at same URL"))
            assertSame(currentStation, fixture.controller.updates.value?.station)
            assertEquals("Current profile at same URL", fixture.controller.updates.value?.track?.title)
            rejectedQueue.dispose()
        }
    }

    @Test
    fun emptyTitlesRebufferingAndErrorResetReturnToStationWithoutRevivingPartialMetadata() {
        Fixture().use { fixture ->
            fixture.controller.onPlaybackStateChanged(Media3Player.STATE_READY)
            fixture.emit(song("First"))
            fixture.emit(song("   "))
            assertNull(fixture.controller.updates.value?.track)
            fixture.emit(Metadata(TextInformationFrame("TPE1", null, listOf("Late artist"))))
            assertNull(fixture.controller.updates.value?.track)
            fixture.emit(song("Second"))
            fixture.controller.onPlaybackStateChanged(Media3Player.STATE_BUFFERING)
            assertNull(fixture.controller.updates.value?.track)
            assertEquals("Station", fixture.controller.presentation(LocalMediaItemTag.of(fixture.station))?.title)
            fixture.controller.onPlaybackStateChanged(Media3Player.STATE_READY)
            fixture.emit(song("After reconnect"))
            // Player.onPlayerError invokes the same explicit clear operation before recovery.
            fixture.controller.clearTrack()
            assertNull(fixture.controller.updates.value?.track)
            assertSame(fixture.station, fixture.controller.updates.value?.station)
            fixture.emit(Metadata(TextInformationFrame("TALB", null, listOf("Late album"))))
            assertNull(fixture.controller.updates.value?.track)
            fixture.assertNoPlaybackMutations()
        }
    }

    @Test
    fun closeRemovesAnalyticsAndQueueSubscriptionsAndIgnoresLatePackets() {
        Fixture().use { fixture ->
            fixture.emit(song("Playing"))
            val publications = fixture.publications
            fixture.controller.close()
            fixture.controller.close()
            verify(fixture.engine).removeAnalyticsListener(fixture.listener)
            fixture.emit(song("Late packet"))
            fixture.queue.append(listOf(station()))
            fixture.queue.index = 1
            requireNotNull(ProfileManager.createProfile(fixture.context, "After close"))
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(fixture.controller.updates.value)
            assertEquals(publications, fixture.publications)
            fixture.assertNoPlaybackMutations()
        }
    }

    private class Fixture : AutoCloseable {
        val context: Application = RuntimeEnvironment.getApplication()
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val station = station()
        var queue: PlayQueue = SinglePlayQueue(station).also { it.init() }
        var source: MediaItem = LocalMediaItemTag.of(station).asMediaItem()
        val player: Player = mock(Player::class.java)
        var engine: ExoPlayer = newEngine()
        val controller: RadioNowPlayingController
        lateinit var listener: AnalyticsListener
        var publications = 0

        init {
            ProfileManager.getActiveProfileId(context)
            `when`(player.context).thenReturn(context)
            `when`(player.prefs).thenReturn(preferences)
            `when`(player.playQueue).thenAnswer { queue }
            doAnswer {
                publications++
                null
            }.`when`(player).onRadioPresentationChanged()
            controller = RadioNowPlayingController(player)
            controller.bindQueue(queue)
            controller.attach(engine)
            captureListener()
            shadowOf(Looper.getMainLooper()).idle()
        }

        fun emit(metadata: Metadata, from: MediaItem? = source, windowIndex: Int = 0) {
            listener.onMetadata(event(from, windowIndex), metadata)
        }

        fun event(from: MediaItem?, windowIndex: Int = 0): AnalyticsListener.EventTime = AnalyticsListener.EventTime(
            0L, from?.let(::timeline) ?: Timeline.EMPTY, windowIndex, null, 0L,
            timeline(source), 0, null, 0L, 0L
        )

        fun attachNewEngine() {
            engine = newEngine()
            controller.attach(engine)
            captureListener()
        }

        fun assertNoPlaybackMutations() {
            val sourceMutations = setOf("setMediaItem", "setMediaItems", "replaceMediaItem", "replaceMediaItems", "prepare", "seekTo", "stop", "release")
            assertTrue(mockingDetails(engine).invocations.none { it.method.name in sourceMutations })
        }

        private fun newEngine(): ExoPlayer = mock(ExoPlayer::class.java).also {
            `when`(it.currentMediaItem).thenAnswer { source }
        }

        private fun captureListener() {
            val capture = ArgumentCaptor.forClass(AnalyticsListener::class.java)
            verify(engine).addAnalyticsListener(capture.capture())
            listener = capture.value
        }

        override fun close() {
            controller.close()
            queue.dispose()
        }
    }

    companion object {
        private fun station() = PlayQueueItem.radioStation("Station", "https://streams.example/radio", "Station details", false, "https://images.example/station.png")
        private fun song(title: String) = Metadata(IcyInfo(byteArrayOf(), title, null))
        private fun timeline(source: MediaItem): Timeline = SinglePeriodTimeline(C.TIME_UNSET, false, true, true, null, source)
    }
}
