/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.gesture

import android.app.Application
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import com.google.android.material.bottomsheet.BottomSheetBehavior
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.schabi.newpipe.R

/** The shared holder clears both actual page layouts; neither page needs its own mini spacer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w500dp-h1000dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class FeedPageClearanceTest {
    @Test
    fun whatsNewClearsTheMiniplayerOnlyWhileItIsOpen() = checkPage(R.layout.fragment_feed)

    @Test
    fun subscriptionEditorClearsTheMiniplayerOnlyWhileItIsOpen() = checkPage(R.layout.fragment_subscription)

    private fun checkPage(layout: Int) {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get()
        activity.setTheme(R.style.LightTheme)
        controller.setup()
        try {
            val root = CoordinatorLayout(activity)
            val holder = FrameLayout(activity).apply { id = R.id.fragment_holder }
            root.addView(holder, CoordinatorLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { bottomMargin = NAVIGATION + SYSTEM_BAR })
            val page = LayoutInflater.from(activity).inflate(layout, holder, false)
            holder.addView(page)
            page.findViewById<View>(R.id.subscription_sort_panel)?.visibility = View.VISIBLE
            val sheet = FrameLayout(activity)
            val behavior = CustomBottomSheetBehavior(activity, null).apply {
                isHideable = true
                peekHeight = MINI_PLAYER
                state = BottomSheetBehavior.STATE_HIDDEN
                setBottomSystemBarInset(SYSTEM_BAR)
            }
            root.addView(sheet, CoordinatorLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { this.behavior = behavior })
            root.addView(
                View(activity).apply {
                    id = R.id.main_bottom_navigation
                    tag = true
                },
                CoordinatorLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, NAVIGATION).apply { gravity = Gravity.BOTTOM }
            )
            // An attached window runs both sheet animation frames and the follow-up layout
            // requested when the behavior changes padding during its sibling's layout pass.
            activity.setContentView(root)
            controller.visible()
            settle()
            assertTrue(root.isAttachedToWindow)
            assertTrue(root.height > NAVIGATION + SYSTEM_BAR + MINI_PLAYER)
            val contentBottom = root.height - NAVIGATION - SYSTEM_BAR
            assertEquals(BottomSheetBehavior.STATE_HIDDEN, behavior.state)
            assertEquals(0, holder.paddingBottom)
            assertEquals(contentBottom, page.bottom)

            behavior.state = BottomSheetBehavior.STATE_COLLAPSED
            settle()
            assertEquals(BottomSheetBehavior.STATE_COLLAPSED, behavior.state)
            assertEquals(MINI_PLAYER, holder.paddingBottom)
            assertEquals(contentBottom - MINI_PLAYER, page.bottom)
            assertEquals(sheet.top, page.bottom)

            // A layout pass or repeated peek update must not accumulate a second spacer.
            behavior.peekHeight = MINI_PLAYER
            root.requestLayout()
            settle()
            assertEquals(MINI_PLAYER, holder.paddingBottom)
            assertEquals(sheet.top, page.bottom)

            behavior.state = BottomSheetBehavior.STATE_HIDDEN
            settle()
            assertEquals(BottomSheetBehavior.STATE_HIDDEN, behavior.state)
            assertEquals(0, holder.paddingBottom)
            assertEquals(contentBottom, page.bottom)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun settle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
    }

    companion object {
        private const val NAVIGATION = 56
        private const val SYSTEM_BAR = 24
        private const val MINI_PLAYER = 80
    }
}
