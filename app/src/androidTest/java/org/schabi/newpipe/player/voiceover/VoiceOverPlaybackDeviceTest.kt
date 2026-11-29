/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.voiceover

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.SurfaceView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.text.CueGroup
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.about.AboutActivity
import org.schabi.newpipe.download.OfflineDownloadFixture
import org.schabi.newpipe.download.OfflinePlaybackMetadata
import org.schabi.newpipe.player.helper.CustomRenderersFactory
import org.schabi.newpipe.player.helper.PlayerHelper
import org.schabi.newpipe.player.resolver.OfflineSubtitleSources
import org.schabi.newpipe.player.visualizer.VisualizerAudioProcessor

class VoiceOverPlaybackDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun twoLocalAudioOutputsFollowVideoPauseSeekSpeedRepeatAndEngineRecoveryWithoutLosingCaptions() {
        OfflineDownloadFixture(context).use { media ->
            media.register()
            val original = tone(File(media.directory, "original.wav"), 440.0)
            val translated = File(media.directory, "translated.mp3").apply {
                val encoded = InstrumentationRegistry.getInstrumentation().context.assets
                    .open("voice-over/translated.mp3.base64").use { it.readBytes() }
                writeBytes(Base64.decode(encoded, Base64.DEFAULT))
            }
            val localData = DataSource.Factory { FileDataSource() }
            val localVoice = ResolvingDataSource.Factory(localData) { specification ->
                check(specification.uri.toString() == AUDIO_URL) { "The voice fixture must never use the network" }
                specification.withUri(Uri.fromFile(translated))
            }
            val offline = OfflinePlaybackMetadata.resolve(context, media.uri())
            val captionLanguage = PlayerHelper.captionLanguageOf(context, offline.subtitles.single())
            val primarySource = {
                val progressive = ProgressiveMediaSource.Factory(localData)
                val videoAndOriginal = MergingMediaSource(
                    progressive.createMediaSource(MediaItem.fromUri(media.uri())),
                    progressive.createMediaSource(MediaItem.fromUri(Uri.fromFile(original)))
                )
                OfflineSubtitleSources.merge(context, videoAndOriginal, offline.subtitles, localData)
            }
            ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
                var primary: ExoPlayer? = null
                var voice: ExoPlayer? = null
                var controller: VoiceOverPlaybackController? = null
                var surface: SurfaceView? = null
                var baseVolume = 0.4f
                var originalGain = 1f
                var primaryAudioAdvanced = false
                var voiceAudioAdvanced = false
                var captionsDelivered = false
                var repeatCount = 0
                val primaryListener = object : Player.Listener {
                    override fun onCues(cueGroup: CueGroup) {
                        if (cueGroup.cues.any { it.text.toString().contains("offline line") }) captionsDelivered = true
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) repeatCount++
                    }
                }
                try {
                    onMain {
                        scenario.onActivity { activity ->
                            surface = SurfaceView(activity).also(activity::setContentView)
                        }
                        primary = primaryPlayer(primarySource(), requireNotNull(surface), captionLanguage).apply {
                            addListener(primaryListener)
                            addAnalyticsListener(object : AnalyticsListener {
                                override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
                                    primaryAudioAdvanced = true
                                }
                            })
                            volume = baseVolume
                        }
                        controller = VoiceOverPlaybackController(
                            audioPlayerFactory = {
                                VoiceOverPlaybackController.createAudioPlayer(context, localVoice).also { audio ->
                                    voice = audio
                                    audio.addAnalyticsListener(object : AnalyticsListener {
                                        override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
                                            voiceAudioAdvanced = true
                                        }
                                    })
                                }
                            },
                            onStateChanged = {},
                            onOriginalGainChanged = { gain ->
                                originalGain = gain
                                primary?.volume = baseVolume * gain
                            }
                        ).apply {
                            setBaseVolume(baseVolume)
                            attach(primary)
                            start(AUDIO_URL)
                        }
                    }
                    await("Both local sources must prepare without resuming paused video") {
                        controller?.state == VoiceOverPlaybackState.PAUSED && primary?.playbackState == Player.STATE_READY
                    }
                    onMain {
                        val video = requireNotNull(primary)
                        val audio = requireNotNull(voice)
                        assertFalse(video.playWhenReady)
                        assertFalse(audio.playWhenReady)
                        assertEquals(1f, originalGain, 0f)
                        assertTrue(video.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO))
                        assertTrue(video.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO))
                        assertTrue(video.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT))
                        assertTrue(audio.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO))
                        assertFalse(audio.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO))
                        video.play()
                    }
                    await("Original and voice audio must both advance while native captions are delivered") {
                        primaryAudioAdvanced && voiceAudioAdvanced && captionsDelivered && controller?.state == VoiceOverPlaybackState.PLAYING
                    }
                    onMain {
                        assertEquals(0.06f, requireNotNull(primary).volume, 0.000001f)
                        assertEquals(0.34f, requireNotNull(voice).volume, 0.000001f)
                        requireNotNull(primary).pause()
                    }
                    await("Pausing primary must pause the companion") { controller?.state == VoiceOverPlaybackState.PAUSED }
                    // PAUSED reflects the main-thread intent before the playback clocks stop.
                    // These messages follow both pause commands; capture on main only after their
                    // playback-thread acknowledgements have been posted back to the app thread.
                    val pauseBarriers = mutableListOf<PlayerMessage>()
                    onMain {
                        for (engine in listOf(requireNotNull(primary), requireNotNull(voice))) {
                            assertFalse(engine.playWhenReady)
                            assertFalse(engine.isPlaying)
                            pauseBarriers += engine.createMessage { _, _ -> }.send()
                        }
                    }
                    check(Looper.myLooper() != Looper.getMainLooper())
                    pauseBarriers.forEach { message ->
                        assertTrue("The player must process its pause command", message.blockUntilDelivered(5_000))
                    }
                    var pausedVideo = 0L
                    var pausedVoice = 0L
                    onMain {
                        pausedVideo = requireNotNull(primary).currentPosition
                        pausedVoice = requireNotNull(voice).currentPosition
                    }
                    SystemClock.sleep(200)
                    onMain {
                        for (engine in listOf(requireNotNull(primary), requireNotNull(voice))) {
                            assertFalse(engine.playWhenReady)
                            assertFalse(engine.isPlaying)
                        }
                        assertEquals(pausedVideo, requireNotNull(primary).currentPosition)
                        assertEquals(pausedVoice, requireNotNull(voice).currentPosition)
                        requireNotNull(primary).playbackParameters = PlaybackParameters(1.5f, 0.9f)
                        requireNotNull(primary).seekTo(5000)
                    }
                    await("A paused seek must align voice and preserve both speed and pitch") {
                        val audio = requireNotNull(voice)
                        controller?.state == VoiceOverPlaybackState.PAUSED && abs(audio.currentPosition - 5000) <= 30 &&
                            audio.playbackParameters == PlaybackParameters(1.5f, 0.9f)
                    }
                    onMain {
                        assertFalse(requireNotNull(primary).playWhenReady)
                        baseVolume = 0f
                        primary?.volume = baseVolume * originalGain
                        requireNotNull(controller).setBaseVolume(baseVolume)
                        requireNotNull(primary).seekTo(1500)
                        requireNotNull(primary).play()
                    }
                    await("A second discontinuity must resume synchronized playback while muted") {
                        controller?.state == VoiceOverPlaybackState.PLAYING && abs(requireNotNull(primary).currentPosition - requireNotNull(voice).currentPosition) <= 150
                    }
                    onMain {
                        assertEquals(0f, requireNotNull(primary).volume, 0f)
                        assertEquals(0f, requireNotNull(voice).volume, 0f)
                        baseVolume = 0.2f
                        primary?.volume = baseVolume * originalGain
                        requireNotNull(controller).setBaseVolume(baseVolume)
                        val oldPrimary = requireNotNull(primary)
                        requireNotNull(controller).attach(null)
                        assertEquals(1f, originalGain, 0f)
                        assertFalse(requireNotNull(voice).playWhenReady)
                        oldPrimary.removeListener(primaryListener)
                        oldPrimary.release()
                        primary = primaryPlayer(primarySource(), requireNotNull(surface), captionLanguage).apply {
                            addListener(primaryListener)
                            seekTo(3000)
                            volume = baseVolume
                        }
                        requireNotNull(controller).attach(primary)
                    }
                    val retainedVoice = voice
                    await("A replacement video engine must reuse voice but remain paused") {
                        controller?.state == VoiceOverPlaybackState.PAUSED && abs(requireNotNull(voice).currentPosition - 3000) <= 30
                    }
                    onMain {
                        assertSame(retainedVoice, voice)
                        val video = requireNotNull(primary)
                        assertFalse(video.playWhenReady)
                        assertTrue(video.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT))
                        video.repeatMode = Player.REPEAT_MODE_ONE
                        video.seekTo(7600)
                        video.play()
                    }
                    await("Native repeat must seek the same translation back to the beginning") {
                        repeatCount > 0 && controller?.state == VoiceOverPlaybackState.PLAYING &&
                            requireNotNull(primary).currentPosition < 3000 &&
                            abs(requireNotNull(primary).currentPosition - requireNotNull(voice).currentPosition) <= 150
                    }
                    onMain {
                        assertNull(requireNotNull(primary).playerError)
                        assertNull(requireNotNull(voice).playerError)
                        requireNotNull(controller).stop()
                        assertEquals(VoiceOverPlaybackState.IDLE, controller?.state)
                        assertEquals(0.2f, requireNotNull(primary).volume, 0f)
                        assertTrue("Turning voice off must preserve primary playback", requireNotNull(primary).playWhenReady)
                    }
                } finally {
                    onMain {
                        controller?.release()
                        primary?.release()
                    }
                }
            }
        }
    }

    private fun primaryPlayer(source: MediaSource, surface: SurfaceView, captionLanguage: String): ExoPlayer = ExoPlayer.Builder(
        context,
        CustomRenderersFactory(context, false, VisualizerAudioProcessor())
    ).build().apply {
        setAudioAttributes(audioAttributes, false)
        trackSelectionParameters = trackSelectionParameters.buildUpon().setPreferredTextLanguage(captionLanguage).build()
        setVideoSurfaceView(surface)
        setMediaSource(source, 1000)
        prepare()
    }

    /** Quiet original audio accompanies the encoded MP3 voice fixture without any network. */
    private fun tone(file: File, frequency: Double): File {
        val sampleRate = 16_000
        val samples = sampleRate * 8
        val bytes = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(36 + samples * 2)
        bytes.put("WAVEfmt ".toByteArray(Charsets.US_ASCII)).putInt(16)
        bytes.putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
        bytes.put("data".toByteArray(Charsets.US_ASCII)).putInt(samples * 2)
        repeat(samples) { sample -> bytes.putShort((sin(2 * PI * frequency * sample / sampleRate) * 2000).toInt().toShort()) }
        file.writeBytes(bytes.array())
        return file
    }

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 15_000
        var done = false
        while (!done && SystemClock.uptimeMillis() < deadline) {
            onMain { done = condition() }
            if (!done) SystemClock.sleep(25)
        }
        assertTrue(message, done)
    }

    private fun onMain(action: () -> Unit) {
        val handler = Handler(Looper.getMainLooper())
        val completed = CountDownLatch(1)
        var failure: Throwable? = null
        val callback = Runnable {
            try {
                action()
            } catch (error: Throwable) {
                failure = error
            } finally {
                completed.countDown()
            }
        }
        handler.post(callback)
        try {
            assertTrue("Voice playback fixture main-thread callback timed out", completed.await(10, TimeUnit.SECONDS))
            failure?.let { throw it }
        } finally {
            handler.removeCallbacks(callback)
        }
    }

    private companion object {
        const val AUDIO_URL = "https://voice.invalid/fixture.mp3"
    }
}
