/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasession

import android.media.MediaMetadata as PlatformMetadata
import android.media.session.MediaController as PlatformController
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataSessionIntegrationTest {
    @Test
    fun songUpdatesReachConnectedMedia3AndPlatformControllersWithoutReplacingPlayback() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val artwork = instrumentation.context.assets.open("audio-artwork/cover.png.base64").bufferedReader().use {
            Base64.decode(it.readText(), Base64.DEFAULT)
        }
        var engine: ExoPlayer? = null
        var wrapper: MetadataSessionPlayer? = null
        var session: MediaSession? = null
        var controller: MediaController? = null
        var platform: PlatformController? = null
        var platformCallback: PlatformController.Callback? = null
        var pendingConnection: ListenableFuture<MediaController>? = null
        var pendingSetup: PlayerMessage? = null
        var resolved: MediaMetadata? = null
        try {
            instrumentation.runOnMainSync {
                val playback = ExoPlayer.Builder(context).build().also { engine = it }
                playback.setMediaItem(
                    MediaItem.Builder().setMediaId("station-a").setUri("https://streams.example/station-a")
                        .setMediaMetadata(MediaMetadata.Builder().setTitle("Station A").build()).build(),
                    12_345L
                )
                // An unprepared item makes this test independent of any station or network. Its
                // position, timeline and source identity must survive the metadata-only update.
                val metadataPlayer = MetadataSessionPlayer(playback) { resolved ?: it }.also { wrapper = it }
                val activeSession = MediaSession.Builder(context, metadataPlayer)
                    .setId("live-metadata-${System.nanoTime()}").build().also { session = it }
                pendingConnection = MediaController.Builder(context, activeSession.token).buildAsync()
                // The source acknowledgement replaces the masking timeline asynchronously. Deliver
                // this message through both loopers before capturing the timeline's identity.
                pendingSetup = playback.createMessage { _, _ -> }
                    .setLooper(playback.applicationLooper).send()
            }
            controller = requireNotNull(pendingConnection).get(10, TimeUnit.SECONDS)
            assertTrue("The initial playback timeline was not acknowledged", requireNotNull(pendingSetup).blockUntilDelivered(10_000))
            pendingSetup = null
            instrumentation.waitForIdleSync()
            val media3Updated = CountDownLatch(1)
            val platformUpdated = CountDownLatch(1)
            var originalTimeline: Timeline? = null
            var originalItem: MediaItem? = null
            var transitions = 0
            var discontinuities = 0
            val updatedMetadata = MediaMetadata.Builder().setTitle("Current song").setArtist("Performer")
                .setArtworkData(artwork, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
            instrumentation.runOnMainSync {
                val connected = requireNotNull(controller)
                assertEquals("Station A", connected.mediaMetadata.title.toString())
                val playback = requireNotNull(engine)
                originalTimeline = playback.currentTimeline
                originalItem = playback.currentMediaItem
                playback.addListener(object : Player.Listener {
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        transitions++
                    }

                    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                        discontinuities++
                    }
                })
                connected.addListener(object : Player.Listener {
                    override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                        if (mediaMetadata.title.toString() == "Current song" && mediaMetadata.artworkData?.contentEquals(artwork) == true) {
                            media3Updated.countDown()
                        }
                    }
                })
                platform = PlatformController(context, requireNotNull(session).platformToken)
                platformCallback = object : PlatformController.Callback() {
                    override fun onMetadataChanged(metadata: PlatformMetadata?) {
                        // Media3 1.11.1 LegacyConversions publishes decoded covers as ALBUM_ART
                        // and DISPLAY_ICON. Text can arrive before the asynchronous bitmap load.
                        if (metadata?.getString(PlatformMetadata.METADATA_KEY_TITLE) == "Current song" &&
                            metadata.getBitmap(PlatformMetadata.METADATA_KEY_ALBUM_ART) != null
                        ) {
                            platformUpdated.countDown()
                        }
                    }
                }.also { requireNotNull(platform).registerCallback(it, Handler(Looper.getMainLooper())) }
                resolved = updatedMetadata
                requireNotNull(wrapper).refreshMetadata()
            }
            assertTrue("The connected Media3 controller did not receive the song update", media3Updated.await(10, TimeUnit.SECONDS))
            assertTrue("The Android media session did not receive the song and decoded artwork", platformUpdated.await(10, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                val metadata = requireNotNull(controller).mediaMetadata
                assertEquals("Current song", metadata.title.toString())
                assertEquals("Performer", metadata.artist.toString())
                assertArrayEquals(artwork, metadata.artworkData)
                assertEquals(MediaMetadata.PICTURE_TYPE_FRONT_COVER, metadata.artworkDataType)
                assertNull(metadata.artworkUri)
                val platformMetadata = requireNotNull(requireNotNull(platform).metadata)
                assertEquals("Current song", platformMetadata.getString(PlatformMetadata.METADATA_KEY_TITLE))
                assertEquals("Performer", platformMetadata.getString(PlatformMetadata.METADATA_KEY_ARTIST))
                val platformArtwork = requireNotNull(platformMetadata.getBitmap(PlatformMetadata.METADATA_KEY_ALBUM_ART))
                assertFalse(platformArtwork.isRecycled)
                assertTrue(platformArtwork.width > 0 && platformArtwork.height > 0)
                val playback = requireNotNull(engine)
                assertSame(originalTimeline, playback.currentTimeline)
                assertSame(originalItem, playback.currentMediaItem)
                assertEquals(12_345L, playback.currentPosition)
                assertEquals(Player.STATE_IDLE, playback.playbackState)
                assertFalse(playback.playWhenReady)
                assertEquals(0, transitions)
                assertEquals(0, discontinuities)
            }
        } finally {
            instrumentation.runOnMainSync {
                pendingSetup?.cancel()
                platformCallback?.let { platform?.unregisterCallback(it) }
                controller?.release()
                if (controller == null) pendingConnection?.cancel(true)
                session?.release()
                wrapper?.close()
                engine?.release()
            }
        }
    }
}
