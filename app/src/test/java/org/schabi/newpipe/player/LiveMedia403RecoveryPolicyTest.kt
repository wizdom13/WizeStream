package org.schabi.newpipe.player

import androidx.media3.common.C
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveMedia403RecoveryPolicyTest {
    private val policy = LiveMedia403RecoveryPolicy()
    private val key = "youtube:live-one"

    @Test
    fun refreshesAfterRepeatedRejectionOfOneTrackAndSegment() {
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_216_000, 0))
        assertFalse(reject(C.TRACK_TYPE_VIDEO, 6_216_000, 100))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_216_000, 300))
        assertTrue(reject(C.TRACK_TYPE_AUDIO, 6_216_000, 900))
    }

    @Test
    fun successfulRetryAndNewSegmentDoNotTriggerPrematureRefresh() {
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_216_000, 0))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_216_000, 300))
        policy.onLoadedSegment(key, C.TRACK_TYPE_AUDIO, 6_216_000, 400)
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_216_000, 600))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_218_000, 900))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_218_000, 1_100))
        assertTrue(reject(C.TRACK_TYPE_AUDIO, 6_218_000, 1_500))
    }

    @Test
    fun successfulLoadWhileBufferingClearsTheFailedSegment() {
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_216_000, 0))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_216_000, 300))
        policy.onLoadedSegment(key, C.TRACK_TYPE_AUDIO, 6_216_000, 400, isReady = false)
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_216_000, 600))
    }

    @Test
    fun cooldownAndBudgetPreventReloadLoopUntilPlaybackIsStable() {
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_216_000, 0))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_216_000, 300))
        assertTrue(reject(C.TRACK_TYPE_AUDIO, 6_216_000, 900))

        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_218_000, 1_000))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_218_000, 1_300))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_218_000, 1_900))

        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_220_000, 16_000))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_220_000, 16_300))
        assertTrue(reject(C.TRACK_TYPE_AUDIO, 6_220_000, 16_900))

        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_222_000, 33_000))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_222_000, 33_300))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_222_000, 33_900))

        policy.onLoadedSegment(key, C.TRACK_TYPE_AUDIO, 6_224_000, 34_000)
        policy.onLoadedSegment(key, C.TRACK_TYPE_AUDIO, 6_226_000, 64_000)
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_228_000, 65_000))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_228_000, 65_300))
        assertTrue(reject(C.TRACK_TYPE_AUDIO, 6_228_000, 65_900))
    }

    @Test
    fun anotherBroadcastGetsItsOwnRecoveryBudget() {
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_216_000, 0))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 6_216_000, 300))
        assertTrue(reject(C.TRACK_TYPE_AUDIO, 6_216_000, 900))
        assertFalse(policy.onRejectedSegment("youtube:live-two", C.TRACK_TYPE_AUDIO, 0, 1_000))
        assertFalse(policy.onRejectedSegment("youtube:live-two", C.TRACK_TYPE_AUDIO, 0, 1_300))
        assertTrue(policy.onRejectedSegment("youtube:live-two", C.TRACK_TYPE_AUDIO, 0, 1_900))
    }

    @Test
    fun pairedFailuresRefreshOnTheSecondRoundAndRespectCooldown() {
        val start = 59_627_242L
        assertFalse(reject(C.TRACK_TYPE_VIDEO, start, 0))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, start, 5))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, start, 181))
        assertTrue(reject(C.TRACK_TYPE_VIDEO, start, 189))
        for (time in listOf(1_333L, 3_400L)) {
            assertFalse(reject(C.TRACK_TYPE_AUDIO, start, time))
            assertFalse(reject(C.TRACK_TYPE_VIDEO, start, time + 1))
        }
    }

    @Test
    fun differentSegmentsAndRecoveredTracksCannotCombine() {
        for (time in listOf(0L, 180L)) {
            assertFalse(reject(C.TRACK_TYPE_AUDIO, 100, time))
            assertFalse(reject(C.TRACK_TYPE_VIDEO, 200, time + 1))
        }
        policy.onLoadedSegment(key, C.TRACK_TYPE_AUDIO, 100, 200)
        assertFalse(reject(C.TRACK_TYPE_VIDEO, 100, 210))
        assertFalse(reject(C.TRACK_TYPE_VIDEO, 100, 350))
        assertFalse(reject(C.TRACK_TYPE_AUDIO, 100, 360))
    }

    @Test
    fun fullLiveAudioRejectionStartsRefreshWhileTheLastSecondIsStillBuffered() {
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_AUDIO, 14_461_194, 0, 1_699))
        assertTrue(policy.onRejectedSegment(key, C.TRACK_TYPE_AUDIO, 14_461_194, 144, 1_699))
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_AUDIO, 14_461_194, 1_249, 415))
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_AUDIO, 14_461_194, 1_300, 23))
    }

    @Test
    fun lowBufferDoesNotCombineDifferentSegmentsOrBypassSuccessfulRetry() {
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_AUDIO, 100, 0, 1_000))
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_AUDIO, 200, 130, 1_000))
        policy.onLoadedSegment(key, C.TRACK_TYPE_AUDIO, 200, 140)
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_AUDIO, 200, 150, 1_000))
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_AUDIO, 200, 240, 2_001))
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_VIDEO, 300, 250, 200))
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_VIDEO, 300, 350, 100))
    }

    @Test
    fun nearSimultaneousRejectionsUseTheRemainingFullLiveBufferOnce() {
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_AUDIO, 100, 0, 1098))
        assertTrue(policy.onRejectedSegment(key, C.TRACK_TYPE_VIDEO, 100, 3, 1095))
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_AUDIO, 100, 543, 555))
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_VIDEO, 100, 544, 554))
    }

    @Test
    fun fullLiveDoesNotCombineDifferentSegmentsOrLateRejections() {
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_AUDIO, 100, 0, 1098))
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_VIDEO, 101, 3, 1095))
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_VIDEO, 100, 543, 555))
    }

    @Test
    fun acceleratedPlaybackDoesNotRefreshEarlyAtNormalSpeed() {
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_AUDIO, 100, 0, 9000))
        assertFalse(policy.onRejectedSegment(key, C.TRACK_TYPE_AUDIO, 100, 144, 9000))
        assertTrue(policy.onRejectedSegment(key, C.TRACK_TYPE_AUDIO, 100, 288, 9000, 4.5f))
    }

    private fun reject(trackType: Int, mediaStartMs: Long, nowMs: Long): Boolean {
        return policy.onRejectedSegment(key, trackType, mediaStartMs, nowMs)
    }
}
