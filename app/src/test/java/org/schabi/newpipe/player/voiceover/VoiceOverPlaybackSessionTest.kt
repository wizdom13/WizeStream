/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.voiceover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceOverPlaybackSessionTest {
    private val gains = mutableListOf<Float>()
    private val states = mutableListOf<VoiceOverPlaybackState>()
    private val session = VoiceOverPlaybackSession(gains::add, states::add)
    private val output = FakeAudioOutput()

    @Test
    fun completingTranslationNeverResumesAPausedVideo() {
        session.start(output, AUDIO_URL, primary(4000, playing = false))
        assertEquals(listOf(AUDIO_URL to 4000L), output.preparations)
        assertFalse(output.playWhenReady)
        assertEquals(0f, output.volume, 0f)
        assertEquals(VoiceOverPlaybackState.PREPARING, session.state)

        output.state = VoiceOverEngineState.READY
        session.synchronize(primary(4000, playing = false), 0)
        assertEquals(VoiceOverPlaybackState.PAUSED, session.state)
        assertFalse(output.playWhenReady)
        assertEquals(1f, session.originalGain, 0f)

        session.synchronize(primary(4000), 10)
        assertPlaying()
        assertTrue("Original plus voice gains retain mixing headroom", session.originalGain + output.volume <= 1f)
    }

    @Test
    fun readyTranslationCatchesUpToVideoThatContinuedDuringPreparation() {
        session.start(output, AUDIO_URL, primary(1000))
        session.synchronize(primary(6000), 100)
        assertEquals(1f, session.originalGain, 0f)
        assertFalse(output.playWhenReady)
        output.state = VoiceOverEngineState.READY
        session.synchronize(primary(6500), 200)
        assertEquals(listOf(6500L), output.seeks)
        assertPlaying()
    }

    @Test
    fun currentMuteFocusAndFadeGainAppliesToBothOutputsWithoutStaleRestoration() {
        startReady()
        session.setBaseVolume(0.2f)
        assertEquals(0.17f, output.volume, 0.000001f)
        assertEquals(0.03f, 0.2f * session.originalGain, 0.000001f)
        session.setBaseVolume(0f)
        assertEquals(0f, output.volume, 0f)
        session.setBaseVolume(0.06f)
        assertEquals(0.051f, output.volume, 0.000001f)
        session.stop()
        assertEquals(1f, gains.last(), 0f)
        assertEquals("The owner recomputes the primary with its current gain", 0.06f, 0.06f * gains.last(), 0f)
        assertEquals(0f, output.volume, 0f)
        assertEquals(1, output.releases)
        assertFalse(session.isActive)
    }

    @Test
    fun primaryBufferingAndFocusSuppressionPauseVoiceWithoutChangingPlaybackIntent() {
        startReady()
        session.synchronize(primary(1200).copy(state = VoiceOverEngineState.BUFFERING, isPlaying = false), 100)
        assertOriginalOnly(VoiceOverPlaybackState.BUFFERING)
        session.synchronize(primary(1200, playing = false), 200)
        assertOriginalOnly(VoiceOverPlaybackState.PAUSED)
        session.synchronize(primary(1200), 300)
        assertPlaying()
        assertEquals(1200L, output.positionMs)
    }

    @Test
    fun companionBufferingRestoresOriginalAndResynchronizesWhenReady() {
        startReady()
        output.state = VoiceOverEngineState.BUFFERING
        session.synchronize(primary(2000), 100)
        assertOriginalOnly(VoiceOverPlaybackState.BUFFERING)
        output.state = VoiceOverEngineState.READY
        session.synchronize(primary(4500), 300)
        assertEquals(listOf(4500L), output.seeks)
        assertPlaying()
    }

    @Test
    fun sponsorSkipUserSeekRepeatAndSpeedPitchFollowPrimaryMediaTime() {
        startReady()
        val fast = VoiceOverRate(1.75f, 0.8f)
        session.synchronize(primary(12_000).copy(rate = fast), 50, forceSeek = true)
        assertEquals(fast, output.rate)
        assertEquals(12_000L, output.positionMs)
        session.synchronize(primary(4000).copy(rate = fast), 100, forceSeek = true)
        session.synchronize(primary(0).copy(rate = fast), 150, forceSeek = true)
        assertEquals(listOf(12_000L, 4000L, 0L), output.seeks)
        assertPlaying()
    }

    @Test
    fun ordinaryDriftCorrectionHasADeadbandAndCannotSeekContinuously() {
        startReady()
        output.positionMs = 900
        session.synchronize(primary(1000), 100)
        assertTrue(output.seeks.isEmpty())
        output.positionMs = 700
        session.synchronize(primary(1000), 250)
        assertEquals(listOf(1000L), output.seeks)
        output.positionMs = 800
        session.synchronize(primary(1500), 500)
        assertOriginalOnly(VoiceOverPlaybackState.BUFFERING)
        assertEquals("Ordinary drift must respect the one-second correction interval", 1, output.seeks.size)
        session.synchronize(primary(2000), 1249)
        assertEquals(1, output.seeks.size)
        session.synchronize(primary(2100), 1250)
        assertEquals(listOf(1000L, 2100L), output.seeks)
        assertPlaying()
    }

    @Test
    fun aSeekThatBuffersDoesNotCauseAnEndlessReadySeekBufferLoop() {
        startReady()
        output.bufferAfterSeek = true
        session.synchronize(primary(5000), 100, forceSeek = true)
        assertOriginalOnly(VoiceOverPlaybackState.BUFFERING)
        session.synchronize(primary(5050), 150)
        output.state = VoiceOverEngineState.READY
        session.synchronize(primary(5090), 190)
        assertEquals(listOf(5000L), output.seeks)
        assertPlaying()
    }

    @Test
    fun engineRebindingAndAdPlaybackSuspendVoiceUntilContentResumes() {
        startReady()
        session.synchronize(null, 100, forceSeek = true)
        assertOriginalOnly(VoiceOverPlaybackState.BUFFERING)
        session.synchronize(primary(7500, playing = false), 200, forceSeek = true)
        assertEquals(7500L, output.positionMs)
        assertOriginalOnly(VoiceOverPlaybackState.PAUSED)
        session.synchronize(primary(7500).copy(isPlayingAd = true), 300)
        assertOriginalOnly(VoiceOverPlaybackState.BUFFERING)
        session.synchronize(primary(7500), 400)
        assertPlaying()
        assertEquals("Recovery reuses the completed translation", 1, output.preparations.size)
    }

    @Test
    fun voiceEndRestoresOriginalAndRewindingCanPlayTheSameTranslationAgain() {
        startReady()
        output.durationMs = 8000
        output.state = VoiceOverEngineState.ENDED
        session.synchronize(primary(8100), 100)
        assertOriginalOnly(VoiceOverPlaybackState.ENDED)
        assertTrue(session.isActive)
        session.synchronize(primary(1000), 200, forceSeek = true)
        assertEquals(listOf(1000L), output.seeks)
        assertPlaying()
        session.synchronize(primary(8000).copy(state = VoiceOverEngineState.ENDED, isPlaying = false), 300)
        assertOriginalOnly(VoiceOverPlaybackState.ENDED)
    }

    @Test
    fun voiceFailureReleasesOnlyTheCompanionAndAReplacementStartsCleanly() {
        startReady()
        output.state = VoiceOverEngineState.FAILED
        session.synchronize(primary(2000), 100)
        assertOriginalOnly(VoiceOverPlaybackState.FAILED)
        assertFalse(session.isActive)
        assertEquals(1, output.releases)
        val replacement = FakeAudioOutput()
        session.start(replacement, "https://voice.example/replacement.mp3", primary(3000, playing = false))
        output.state = VoiceOverEngineState.READY
        session.synchronize(primary(3000, playing = false), 200)
        assertEquals(VoiceOverPlaybackState.PREPARING, session.state)
        assertFalse(output.playWhenReady)
        replacement.state = VoiceOverEngineState.READY
        session.synchronize(primary(3000, playing = false), 300)
        assertEquals(VoiceOverPlaybackState.PAUSED, session.state)
        assertEquals(1, output.releases)
    }

    @Test
    fun invalidVolumeIsSilentAndOutOfRangeValuesNeverBoostTheMix() {
        startReady()
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f)) {
            session.setBaseVolume(invalid)
            assertEquals(0f, output.volume, 0f)
        }
        session.setBaseVolume(2f)
        assertEquals(0.85f, output.volume, 0f)
        assertEquals(1f, output.volume + session.originalGain, 0f)
    }

    private fun startReady() {
        session.start(output, AUDIO_URL, primary(1000))
        output.state = VoiceOverEngineState.READY
        session.synchronize(primary(1000), 0)
    }

    private fun primary(positionMs: Long, playing: Boolean = true) = VoiceOverPrimaryState(positionMs, VoiceOverEngineState.READY, playing)

    private fun assertPlaying() {
        assertEquals(VoiceOverPlaybackState.PLAYING, session.state)
        assertTrue(output.playWhenReady)
        assertEquals(0.85f, output.volume, 0f)
        assertEquals(0.15f, session.originalGain, 0f)
    }

    private fun assertOriginalOnly(state: VoiceOverPlaybackState) {
        assertEquals(state, session.state)
        assertFalse(output.playWhenReady)
        assertEquals(0f, output.volume, 0f)
        assertEquals(1f, session.originalGain, 0f)
    }

    private class FakeAudioOutput : VoiceOverAudioOutput {
        override var positionMs = 0L
        override var durationMs: Long? = 60_000
        override var state = VoiceOverEngineState.BUFFERING
        override var playWhenReady = false
        override var rate = VoiceOverRate()
        override var volume = 1f
        var bufferAfterSeek = false
        var releases = 0
        val preparations = mutableListOf<Pair<String, Long>>()
        val seeks = mutableListOf<Long>()

        override fun prepare(audioUrl: String, positionMs: Long) {
            preparations += audioUrl to positionMs
            this.positionMs = positionMs
        }

        override fun seekTo(positionMs: Long) {
            seeks += positionMs
            this.positionMs = positionMs
            state = if (bufferAfterSeek) VoiceOverEngineState.BUFFERING else VoiceOverEngineState.READY
        }

        override fun release() {
            releases++
        }
    }

    private companion object {
        const val AUDIO_URL = "https://voice.example/translated.mp3"
    }
}
