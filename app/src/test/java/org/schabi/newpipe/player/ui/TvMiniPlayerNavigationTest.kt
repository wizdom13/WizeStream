/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Activity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TvMiniPlayerNavigationTest {
    @Test
    fun edgeReachesCloseAndUpReturnsWithoutStealingGridOrScrollKeys() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            val root = CoordinatorLayout(context)
            val content = FrameLayout(context)
            val list = RecyclerView(context)
            list.layoutManager = GridLayoutManager(context, 2)
            list.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun getItemCount() = 1000
                override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                    val row = View(context).apply {
                        id = R.id.itemVideoTitleView
                        isFocusableInTouchMode = true
                        layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 80)
                    }
                    return object : RecyclerView.ViewHolder(row) {}
                }
            }
            content.addView(list)
            root.addView(content)
            val sheet = FrameLayout(context).apply { id = R.id.overlay_layout }
            val close = View(context).apply {
                id = R.id.overlay_close_button
                isFocusableInTouchMode = true
                isClickable = true
            }
            sheet.addView(close)
            val params = CoordinatorLayout.LayoutParams(800, 400).apply {
                behavior = BottomSheetBehavior<FrameLayout>().apply { peekHeight = 60 }
            }
            root.addView(sheet, params)
            context.setContentView(root)
            root.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 800, 500)
            val nav = TvMiniPlayerNavigation(content, sheet)
            fun press(code: Int) = nav.dispatch(KeyEvent(KeyEvent.ACTION_DOWN, code))
            assertTrue(list.getChildAt(0).requestFocus())
            assertFalse(press(KeyEvent.KEYCODE_DPAD_RIGHT))
            val edge = list.getChildAt(1)
            assertTrue(edge.requestFocus())
            assertFalse(press(KeyEvent.KEYCODE_DPAD_DOWN))
            assertTrue(press(KeyEvent.KEYCODE_DPAD_RIGHT))
            assertTrue(close.isFocused)
            assertTrue(press(KeyEvent.KEYCODE_DPAD_UP))
            assertTrue(edge.isFocused)
            close.visibility = View.GONE
            assertFalse(press(KeyEvent.KEYCODE_DPAD_RIGHT))
        }
    }
}
