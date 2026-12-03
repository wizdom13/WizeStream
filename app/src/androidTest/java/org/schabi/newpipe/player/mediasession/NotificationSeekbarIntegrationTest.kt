/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasession

import android.media.MediaMetadata as PlatformMetadata
import android.media.session.MediaController as PlatformController
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.player.notification.NotificationActionData
import org.schabi.newpipe.player.notification.NotificationConstants

/** Tests the platform session contract, not the OEM's rendering of its notification controls. */
class NotificationSeekbarIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun preparedAudioPublishesPlatformProgressAndAcceptsSeeksWithoutReplacingActions() {
        val audio = silentWav()
        val localFile = File.createTempFile("notification-seekbar-", ".wav", context.cacheDir)
        try {
            localFile.writeBytes(audio)
            checkSession(Uri.fromFile(localFile), null)
            // Exercise a remote media identity with deterministic bytes, without an Internet
            // service, cleartext exemption or changing the app's production network policy.
            checkSession(Uri.parse("https://media.example/notification-seekbar.wav"), audio)
        } finally {
            localFile.delete()
        }
    }

    private fun checkSession(uri: Uri, remoteBytes: ByteArray?) {
        var engine: ExoPlayer? = null
        var wrapper: MetadataSessionPlayer? = null
        var session: MediaSession? = null
        var controller: MediaController? = null
        var platform: PlatformController? = null
        var connection: ListenableFuture<MediaController>? = null
        var title = "Prepared audio"
        var manualSeeks = 0
        val expectedActions = listOf(NotificationConstants.ACTION_REPEAT, NotificationConstants.ACTION_CLOSE)
        try {
            instrumentation.runOnMainSync {
                val factory = if (remoteBytes == null) {
                    DefaultMediaSourceFactory(context)
                } else {
                    DefaultMediaSourceFactory(DataSource.Factory { ByteArrayDataSource(remoteBytes) })
                }
                val playback = ExoPlayer.Builder(context).setMediaSourceFactory(factory).build().also { engine = it }
                playback.volume = 0f
                playback.setMediaItem(MediaItem.Builder().setMediaId(uri.toString()).setUri(uri).build())
                val resolved = MetadataSessionPlayer(ManualSeekSessionPlayer(playback) { manualSeeks++ }) { base ->
                    base.buildUpon().setTitle(title).build()
                }.also { wrapper = it }
                val customCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().apply {
                    expectedActions.forEach { add(MediaSessionActionProvider.commandFor(it)) }
                }.build()
                val buttons = expectedActions.mapIndexed { index, action ->
                    MediaSessionActionProvider.buttonFor(NotificationActionData(action, action, android.R.drawable.ic_media_play), index == 0)
                }
                val callback = object : MediaSession.Callback {
                    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                        .setAvailableSessionCommands(customCommands).build()
                }
                val activeSession = MediaSession.Builder(context, resolved).setId("seekbar-${System.nanoTime()}")
                    .setCallback(callback).setMediaButtonPreferences(buttons).build().also { session = it }
                connection = MediaController.Builder(context, activeSession.token).setConnectionHints(
                    Bundle().apply { putBoolean(MediaController.KEY_MEDIA_NOTIFICATION_CONTROLLER_FLAG, true) }
                ).buildAsync()
                platform = PlatformController(context, activeSession.platformToken)
                playback.prepare()
            }
            controller = requireNotNull(connection).get(10, TimeUnit.SECONDS)
            waitFor("Prepared audio must export a duration and seek action") {
                val playback = requireNotNull(engine)
                val platformController = requireNotNull(platform)
                val platformState = platformController.playbackState
                check(playback.playerError == null) { "Audio fixture failed: ${playback.playerError}" }
                playback.playbackState == Player.STATE_READY && playback.duration > 0 &&
                    platformController.metadata?.getLong(PlatformMetadata.METADATA_KEY_DURATION) == playback.duration &&
                    platformState != null && platformState.actions and PlaybackState.ACTION_SEEK_TO != 0L &&
                    platformState.customActions.map { it.action } == expectedActions
            }
            instrumentation.runOnMainSync {
                val connected = requireNotNull(controller)
                assertEquals(10_000L, connected.duration)
                assertTrue(connected.isCurrentMediaItemSeekable)
                assertTrue(connected.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
                assertEquals(1, connected.currentTimeline.windowCount)
                requireNotNull(platform).transportControls.seekTo(2_500)
            }
            waitFor("Platform seeking must reach the wrapped engine") {
                engine?.currentPosition == 2_500L && platform?.playbackState?.position == 2_500L
            }
            instrumentation.runOnMainSync { requireNotNull(platform).transportControls.seekTo(0) }
            waitFor("Seeking back to zero must remain available") {
                engine?.currentPosition == 0L && platform?.playbackState?.position == 0L
            }
            instrumentation.runOnMainSync {
                assertEquals(2, manualSeeks)
                title = "Resolved audio title"
                requireNotNull(wrapper).refreshMetadata()
            }
            waitFor("A metadata update must keep the seekbar contract") {
                val metadata = requireNotNull(platform).metadata
                metadata?.getString(PlatformMetadata.METADATA_KEY_TITLE) == title &&
                    metadata.getLong(PlatformMetadata.METADATA_KEY_DURATION) == 10_000L
            }
            instrumentation.runOnMainSync {
                assertEquals(uri, engine?.currentMediaItem?.localConfiguration?.uri)
                assertEquals(0L, engine?.currentPosition)
                requireNotNull(engine).play()
            }
            waitFor("Prepared audio must advance without a video UI") { requireNotNull(engine).currentPosition >= 100 }
            instrumentation.runOnMainSync { requireNotNull(engine).pause() }
            waitFor("The platform session must publish paused progress") { platform?.playbackState?.state == PlaybackState.STATE_PAUSED }
            instrumentation.runOnMainSync {
                val state = requireNotNull(requireNotNull(platform).playbackState)
                assertTrue(abs(requireNotNull(engine).currentPosition - state.position) <= 100)
                assertEquals(expectedActions, state.customActions.map { it.action })
                assertFalse(requireNotNull(engine).playWhenReady)
            }
        } finally {
            instrumentation.runOnMainSync {
                controller?.release()
                if (controller == null) connection?.cancel(true)
                session?.release()
                wrapper?.close()
                engine?.release()
            }
        }
    }

    private fun waitFor(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            Thread.sleep(25)
        }
        throw AssertionError(description)
    }

    private fun silentWav(): ByteArray {
        val sampleRate = 16_000
        val dataSize = sampleRate * 2 * 10
        return ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()
    }
}
