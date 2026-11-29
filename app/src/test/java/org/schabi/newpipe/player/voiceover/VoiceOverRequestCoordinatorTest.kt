/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.voiceover

import java.io.IOException
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceOverRequestCoordinatorTest {
    @Test
    fun bindingAndPlaybackCallbacksNeverRequestTranslationWithoutExplicitStart() {
        Fixture().use { fixture ->
            fixture.coordinator.bind(PROFILE, fixture.item)
            fixture.coordinator.onPlaybackState(VoiceOverPlaybackState.PLAYING)
            fixture.coordinator.bind(PROFILE, fixture.item)
            assertTrue(fixture.provider.pending.isEmpty())
            assertEquals(VoiceOverPhase.IDLE, fixture.coordinator.state.value.phase)
            assertFalse(fixture.coordinator.start("another-profile", fixture.item, request()))
            assertFalse(fixture.coordinator.start(PROFILE, Any(), request()))
            assertTrue(fixture.provider.pending.isEmpty())
            assertTrue(fixture.coordinator.start(PROFILE, fixture.item, request()))
            assertEquals(1, fixture.provider.pending.size)
            assertEquals(VoiceOverPhase.STARTING, fixture.coordinator.state.value.phase)
        }
    }

    @Test
    fun cancellationIgnoresLateProgressAndCompletionEvenFromANonCooperativeProvider() {
        Fixture().use { fixture ->
            fixture.start()
            val pending = fixture.provider.pending.single()
            pending.progress(VoiceOverProgress(VoiceOverProgress.Phase.QUEUED, 30))
            assertEquals(30L, fixture.coordinator.state.value.estimatedRemainingSeconds)
            fixture.coordinator.stop()
            pending.progress(VoiceOverProgress(VoiceOverProgress.Phase.TRANSLATING, 5))
            pending.complete(VoiceOverResult.Success(AUDIO_URL))
            assertEquals(VoiceOverPhase.IDLE, fixture.coordinator.state.value.phase)
            assertTrue(fixture.startedAudio.isEmpty())
            assertTrue(fixture.modeChanges.isEmpty())
        }
    }

    @Test
    fun aReplacementTargetOwnsProgressAndRejectsTheEarlierTranslation() {
        Fixture().use { fixture ->
            fixture.start(request("ru"))
            val old = fixture.provider.pending.single()
            fixture.coordinator.start(PROFILE, fixture.item, request("en"))
            val replacement = fixture.provider.pending.last()
            replacement.progress(VoiceOverProgress(VoiceOverProgress.Phase.TRANSLATING, 8))
            old.progress(VoiceOverProgress(VoiceOverProgress.Phase.QUEUED, 100))
            old.complete(VoiceOverResult.Success("https://voice.example/old.mp3"))
            assertEquals("en", fixture.coordinator.state.value.request?.targetLanguage)
            assertEquals(VoiceOverPhase.TRANSLATING, fixture.coordinator.state.value.phase)
            assertEquals(8L, fixture.coordinator.state.value.estimatedRemainingSeconds)
            assertTrue(fixture.startedAudio.isEmpty())
            replacement.complete(VoiceOverResult.Success(AUDIO_URL))
            assertEquals(listOf(AUDIO_URL), fixture.startedAudio)
            assertEquals(listOf(true), fixture.modeChanges)
            assertEquals(VoiceOverPhase.PREPARING, fixture.coordinator.state.value.phase)
            replacement.progress(VoiceOverProgress(VoiceOverProgress.Phase.QUEUED, 100))
            assertEquals(VoiceOverPhase.PREPARING, fixture.coordinator.state.value.phase)
            fixture.coordinator.onPlaybackState(VoiceOverPlaybackState.PLAYING)
            replacement.progress(VoiceOverProgress(VoiceOverProgress.Phase.TRANSLATING, 5))
            assertEquals("Late provider progress must not replace playback state", VoiceOverPhase.PLAYING, fixture.coordinator.state.value.phase)
        }
    }

    @Test
    fun equalUrlsStillRepresentDistinctQueueOccurrences() {
        Fixture().use { fixture ->
            val first = QueueOccurrence("https://www.youtube.com/watch?v=$VIDEO_ID")
            val duplicate = first.copy()
            assertEquals(first, duplicate)
            fixture.coordinator.bind(PROFILE, first)
            fixture.coordinator.start(PROFILE, first, request())
            val pending = fixture.provider.pending.single()
            fixture.coordinator.bind(PROFILE, duplicate)
            assertFalse(fixture.coordinator.matches(PROFILE, first))
            assertTrue(fixture.coordinator.matches(PROFILE, duplicate))
            pending.complete(VoiceOverResult.Success(AUDIO_URL))
            assertTrue(fixture.startedAudio.isEmpty())
            assertEquals(VoiceOverPhase.IDLE, fixture.coordinator.state.value.phase)
        }
    }

    @Test
    fun aProfileChangeCancelsPendingWorkAndStopsAnActiveTranslation() {
        Fixture().use { fixture ->
            fixture.start()
            val pending = fixture.provider.pending.single()
            fixture.coordinator.bind("kids-profile", fixture.item)
            pending.progress(VoiceOverProgress(VoiceOverProgress.Phase.TRANSLATING))
            pending.complete(VoiceOverResult.Success(AUDIO_URL))
            assertTrue(fixture.startedAudio.isEmpty())
            assertEquals(VoiceOverPhase.IDLE, fixture.coordinator.state.value.phase)
            fixture.coordinator.start("kids-profile", fixture.item, request())
            fixture.provider.pending.last().complete(VoiceOverResult.Success(AUDIO_URL))
            assertTrue(fixture.coordinator.isPlaybackActive)
            val stopsBefore = fixture.stoppedAudio
            fixture.coordinator.bind(PROFILE, fixture.item)
            assertEquals(stopsBefore + 1, fixture.stoppedAudio)
            assertEquals(listOf(true, false), fixture.modeChanges)
            assertFalse(fixture.coordinator.isPlaybackActive)
        }
    }

    @Test
    fun completionChecksCurrentProfileAndOccurrenceAgainBeforeStartingAudio() {
        Fixture().use { fixture ->
            fixture.start()
            fixture.current = false
            fixture.provider.pending.single().progress(VoiceOverProgress(VoiceOverProgress.Phase.TRANSLATING, 10))
            assertEquals(VoiceOverPhase.STARTING, fixture.coordinator.state.value.phase)
            fixture.provider.pending.single().complete(VoiceOverResult.Success(AUDIO_URL))
            assertTrue(fixture.startedAudio.isEmpty())
            assertEquals(VoiceOverPhase.IDLE, fixture.coordinator.state.value.phase)
            assertFalse(fixture.coordinator.isPlaybackActive)
        }
    }

    @Test
    fun synchronousIdleObserversSeeInactivePlaybackAndAlreadyStoppedAudio() {
        Fixture().use { fixture ->
            fixture.start()
            fixture.provider.pending.single().complete(VoiceOverResult.Success(AUDIO_URL))
            val stopsBefore = fixture.stoppedAudio
            fixture.coordinator.stop()
            assertEquals(false to stopsBefore + 1, fixture.idleObservations.last())
        }
    }

    @Test
    fun uploadLoginAndUnsupportedOutcomesAreTerminalAndNeverStartAudio() {
        val outcomes = listOf(
            VoiceOverResult.NeedsAudioUpload to VoiceOverPhase.NEEDS_AUDIO_UPLOAD,
            VoiceOverResult.NeedsLogin to VoiceOverPhase.NEEDS_LOGIN,
            VoiceOverResult.Unsupported("unsupported_pair") to VoiceOverPhase.FAILED,
            VoiceOverResult.Failure("service_unavailable", true) to VoiceOverPhase.FAILED
        )
        for ((result, phase) in outcomes) {
            Fixture().use { fixture ->
                fixture.start()
                fixture.provider.pending.single().complete(result)
                assertEquals(phase, fixture.coordinator.state.value.phase)
                assertFalse(fixture.coordinator.state.value.isRequesting)
                assertFalse(fixture.coordinator.isPlaybackActive)
                assertTrue(fixture.startedAudio.isEmpty())
                assertTrue(fixture.modeChanges.isEmpty())
            }
        }
    }

    @Test
    fun playbackFailureRestoresModeAndLatePlaybackCallbacksCannotReviveIt() {
        Fixture().use { fixture ->
            fixture.start()
            fixture.provider.pending.single().complete(VoiceOverResult.Success(AUDIO_URL))
            fixture.coordinator.onPlaybackState(VoiceOverPlaybackState.IDLE)
            assertEquals(VoiceOverPhase.PREPARING, fixture.coordinator.state.value.phase)
            for (state in listOf(VoiceOverPlaybackState.PLAYING, VoiceOverPlaybackState.BUFFERING, VoiceOverPlaybackState.PAUSED, VoiceOverPlaybackState.ENDED)) {
                fixture.coordinator.onPlaybackState(state)
                assertEquals(state.name, fixture.coordinator.state.value.phase.name)
                assertTrue(fixture.coordinator.isPlaybackActive)
            }
            // The playback controller restores current gain before reporting this terminal state.
            fixture.coordinator.onPlaybackState(VoiceOverPlaybackState.FAILED)
            assertEquals(listOf(true, false), fixture.modeChanges)
            assertFalse(fixture.coordinator.isPlaybackActive)
            assertEquals("audio_playback_error", fixture.coordinator.state.value.failure)
            fixture.coordinator.onPlaybackState(VoiceOverPlaybackState.PLAYING)
            assertEquals(VoiceOverPhase.FAILED, fixture.coordinator.state.value.phase)
            fixture.coordinator.stop()
            assertEquals("Stopping a failed session must not restore mode twice", listOf(true, false), fixture.modeChanges)
        }
    }

    @Test
    fun synchronouslyCompletedRequestsCanBeStoppedAndStartedAgain() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val started = mutableListOf<String>()
        var requests = 0
        val provider = object : VoiceOverProvider {
            override suspend fun translate(request: VoiceOverRequest, onProgress: (VoiceOverProgress) -> Unit): VoiceOverResult {
                requests++
                return VoiceOverResult.Success(AUDIO_URL)
            }
        }
        val coordinator = VoiceOverRequestCoordinator(scope, provider, started::add, {}, {}, {})
        val item = Any()
        try {
            coordinator.bind(PROFILE, item)
            repeat(2) {
                assertTrue(coordinator.start(PROFILE, item, request()))
                assertEquals(VoiceOverPhase.PREPARING, coordinator.state.value.phase)
                coordinator.stop()
                assertEquals(VoiceOverPhase.IDLE, coordinator.state.value.phase)
            }
            assertEquals(2, requests)
            assertEquals(listOf(AUDIO_URL, AUDIO_URL), started)
        } finally {
            coordinator.stop()
            scope.cancel()
        }
    }

    @Test
    fun cooperativeCancellationStaysIdleAndUnexpectedProviderErrorsBecomeFailure() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val deferred = CompletableDeferred<VoiceOverResult>()
        var throwOnNextCall = false
        val provider = object : VoiceOverProvider {
            override suspend fun translate(request: VoiceOverRequest, onProgress: (VoiceOverProgress) -> Unit): VoiceOverResult {
                if (throwOnNextCall) throw IOException("Offline")
                return deferred.await()
            }
        }
        val started = mutableListOf<String>()
        val coordinator = VoiceOverRequestCoordinator(scope, provider, started::add, {}, {}, {})
        val item = Any()
        try {
            coordinator.bind(PROFILE, item)
            coordinator.start(PROFILE, item, request())
            coordinator.stop()
            deferred.complete(VoiceOverResult.Success(AUDIO_URL))
            assertEquals(VoiceOverPhase.IDLE, coordinator.state.value.phase)
            throwOnNextCall = true
            coordinator.start(PROFILE, item, request())
            assertEquals(VoiceOverPhase.FAILED, coordinator.state.value.phase)
            assertEquals("network_error", coordinator.state.value.failure)
            assertTrue(started.isEmpty())
        } finally {
            coordinator.stop()
            scope.cancel()
        }
    }

    private class Fixture : AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val provider = ControlledProvider()
        val item = Any()
        val startedAudio = mutableListOf<String>()
        val modeChanges = mutableListOf<Boolean>()
        val idleObservations = mutableListOf<Pair<Boolean, Int>>()
        var stoppedAudio = 0
        var current = true
        lateinit var coordinator: VoiceOverRequestCoordinator
            private set

        init {
            coordinator = VoiceOverRequestCoordinator(
                scope,
                provider,
                startedAudio::add,
                { stoppedAudio++ },
                { modeChanges += coordinator.isPlaybackActive },
                {
                    if (coordinator.state.value.phase == VoiceOverPhase.IDLE) {
                        idleObservations += coordinator.isPlaybackActive to stoppedAudio
                    }
                },
                { _, _ -> current }
            )
        }

        fun start(translationRequest: VoiceOverRequest = request()) {
            coordinator.bind(PROFILE, item)
            assertTrue(coordinator.start(PROFILE, item, translationRequest))
        }

        override fun close() {
            coordinator.stop()
            scope.cancel()
            provider.pending.filterNot { it.completed }.forEach { it.complete(VoiceOverResult.Failure("test_cleanup")) }
        }
    }

    private class ControlledProvider : VoiceOverProvider {
        val pending = mutableListOf<Pending>()

        override suspend fun translate(request: VoiceOverRequest, onProgress: (VoiceOverProgress) -> Unit): VoiceOverResult = suspendCoroutine {
            // Deliberately ignores cancellation, exercising the coordinator's generation guard.
            pending += Pending(onProgress, it)
        }
    }

    private class Pending(val progress: (VoiceOverProgress) -> Unit, private val continuation: Continuation<VoiceOverResult>) {
        var completed = false
            private set

        fun complete(result: VoiceOverResult) {
            check(!completed)
            completed = true
            continuation.resume(result)
        }
    }

    private data class QueueOccurrence(val url: String)

    private companion object {
        const val PROFILE = "default-profile"
        const val VIDEO_ID = "abcdefghijk"
        const val AUDIO_URL = "https://voice.example/translated.mp3"
        fun request(target: String = "ru") = VoiceOverRequest(VIDEO_ID, 120, VoiceOverLanguages.AUTO, target)
    }
}
