package org.schabi.newpipe.player.ui

import android.content.Context
import android.util.AttributeSet
import android.view.InputDevice
import android.view.MotionEvent
import android.widget.HorizontalScrollView

/** Observe the entire gesture, including touches consumed by individual action buttons. */
class ExpandedControlsScrollView(context: Context, attrs: AttributeSet?) : HorizontalScrollView(context, attrs) {
    var onInteractionChanged: Runnable? = null
    var interacting = false
        private set

    fun bindTimeout(handler: android.os.Handler, resume: Runnable) {
        onInteractionChanged = Runnable {
            if (interacting) handler.removeCallbacksAndMessages(null) else resume.run()
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) setActive(true)
        val handled = super.dispatchTouchEvent(event)
        if (handled && event.actionMasked == MotionEvent.ACTION_DOWN && event.isFromSource(InputDevice.SOURCE_MOUSE)) {
            // Keep a primary click in the scrollable row even if the player sheet can drag.
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL ||
            (!handled && event.actionMasked == MotionEvent.ACTION_DOWN)
        ) {
            setActive(false)
        }
        return handled
    }

    private fun setActive(active: Boolean) {
        if (interacting == active) return
        interacting = active
        onInteractionChanged?.run()
    }

    override fun onDetachedFromWindow() {
        interacting = false
        super.onDetachedFromWindow()
    }
}
