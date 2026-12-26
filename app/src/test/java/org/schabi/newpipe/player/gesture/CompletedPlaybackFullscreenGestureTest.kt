package org.schabi.newpipe.player.gesture

import android.view.MotionEvent
import com.google.android.material.bottomsheet.BottomSheetBehavior
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompletedPlaybackFullscreenGestureTest {
    @Test
    fun completedPlaybackStillClassifiesDownwardFullscreenSwipe() {
        val classifier = SingleFingerGestureClassifier(40f)
        val state = classifier.update(
            totalDeltaX = 0f,
            totalDeltaY = 120f,
            fullscreenSwipeEligible = true
        )

        assertEquals(SingleFingerGestureClassifier.State.FULLSCREEN_SWIPE, state)
    }

    @Test
    fun cancelledHomeSwipeNeverTogglesFullscreen() {
        for (state in listOf(BottomSheetBehavior.STATE_COLLAPSED, BottomSheetBehavior.STATE_EXPANDED)) {
            assertFalse(MainPlayerGestureListener.shouldCompleteFullscreenSwipe(MotionEvent.ACTION_CANCEL, false, state))
            assertFalse(MainPlayerGestureListener.shouldCompleteFullscreenSwipe(MotionEvent.ACTION_CANCEL, true, state))
        }
    }

    @Test
    fun onlyExpandedPlayersCanEnterFullscreenAndFullscreenPlayersCanStillExit() {
        for (state in listOf(null, BottomSheetBehavior.STATE_COLLAPSED, BottomSheetBehavior.STATE_DRAGGING, BottomSheetBehavior.STATE_SETTLING)) {
            assertFalse(MainPlayerGestureListener.shouldCompleteFullscreenSwipe(MotionEvent.ACTION_UP, false, state))
        }
        assertTrue(MainPlayerGestureListener.shouldCompleteFullscreenSwipe(MotionEvent.ACTION_UP, false, BottomSheetBehavior.STATE_EXPANDED))
        assertTrue(MainPlayerGestureListener.shouldCompleteFullscreenSwipe(MotionEvent.ACTION_UP, true, null))
    }
}
